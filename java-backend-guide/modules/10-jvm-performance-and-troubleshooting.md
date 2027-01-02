# 10. JVM performance and troubleshooting

> **What this covers:** how the JVM turns bytecode into fast machine code, and how to find out what a running JVM is doing when it is slow, stuck or out of memory. First the interpreter, the C1 and C2 compilers and tiered compilation, what the JIT does with a profile (inlining, devirtualization, deoptimization), and the start-up and warm-up work that class data sharing and the ahead-of-time cache remove. Then how to measure honestly with JMH, and the diagnostic toolbox: `jcmd` and its older siblings, JDK Flight Recorder, thread dumps and heap dumps. Last, what each `OutOfMemoryError` means, why a container kills a JVM whose heap looks fine, Native Memory Tracking, and a playbook for CPU spikes, slow leaks and peak-hour OOMs.
> **Prerequisites:** [08. JVM memory and class loading § 1. Runtime data areas: heap, stacks, Metaspace, code cache and native memory](08-jvm-memory-and-class-loading.md#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory), [08. JVM memory and class loading § 3. Allocation: TLABs, escape analysis and scalar replacement](08-jvm-memory-and-class-loading.md#3-allocation-tlabs-escape-analysis-and-scalar-replacement), [09. JVM garbage collection § 8. Sizing and tuning: heap size, pause goals, containers and GC logs](09-jvm-garbage-collection.md#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs), [09. JVM garbage collection § 9. Safepoints and time-to-safepoint](09-jvm-garbage-collection.md#9-safepoints-and-time-to-safepoint)
> **Leads to:** [11. Threads and the JMM](11-concurrency-threads-and-jmm.md), [12. Locks, atomics and concurrent collections](12-concurrency-locks-atomics-collections.md), [13. Executors and `CompletableFuture`](13-concurrency-executors-and-completablefuture.md), [21. Spring Boot Actuator and operations](21-spring-boot-actuator-and-operations.md), [44. Observability: logging, metrics and SLOs](44-observability-logging-metrics-slos.md), [49. Containers, Kubernetes and AWS](49-containers-kubernetes-and-aws.md), [54. Architect production scenarios](54-architect-production-scenarios.md)
> **Applies to:** Java 25, HotSpot (the OpenJDK JVM), JMH 1.37
> **Study time:** ~7 hours reading + ~4 hours exercises
> **Short on time:** [1. How the JVM runs your code: the interpreter, C1, C2 and tiered compilation](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation), [7. Thread dumps: states, deadlocks and contention](#7-thread-dumps-states-deadlocks-and-contention), [9. `OutOfMemoryError` kinds and what each one means](#9-outofmemoryerror-kinds-and-what-each-one-means), [11. A troubleshooting playbook: CPU spikes, slow leaks and peak-hour OOM](#11-a-troubleshooting-playbook-cpu-spikes-slow-leaks-and-peak-hour-oom), then [Q10.01](#q10-01), [Q10.16](#q10-16), [Q10.23](#q10-23), [Q10.25](#q10-25), [Q10.30](#q10-30) and the [Summary](#summary).
> **Labs:** [`labs/jvm/`](../labs/jvm/), package `dev.interview.jvm.m10`. Run: `JAVA_HOME=$(/usr/libexec/java_home -v 25) mvn -q -f java-backend-guide/labs/pom.xml -pl jvm -am verify`. Needs Docker: no.

## Contents

1. [How the JVM runs your code: the interpreter, C1, C2 and tiered compilation](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation)
2. [What the JIT does: inlining, devirtualization, intrinsics and deoptimization](#2-what-the-jit-does-inlining-devirtualization-intrinsics-and-deoptimization)
3. [Warm-up and start-up: class data sharing and the ahead-of-time cache](#3-warm-up-and-start-up-class-data-sharing-and-the-ahead-of-time-cache)
4. [Microbenchmarking with JMH, and why naive timing lies](#4-microbenchmarking-with-jmh-and-why-naive-timing-lies)
5. [The diagnostic command-line tools: `jcmd`, `jstack`, `jmap`, `jstat` and `jinfo`](#5-the-diagnostic-command-line-tools-jcmd-jstack-jmap-jstat-and-jinfo)
6. [Profiling with JDK Flight Recorder and Mission Control](#6-profiling-with-jdk-flight-recorder-and-mission-control)
7. [Thread dumps: states, deadlocks and contention](#7-thread-dumps-states-deadlocks-and-contention)
8. [Heap dumps and memory leaks: capture, dominator trees and retained size](#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)
9. [`OutOfMemoryError` kinds and what each one means](#9-outofmemoryerror-kinds-and-what-each-one-means)
10. [Containers and native memory: OOMKilled vs Java OOM, and Native Memory Tracking](#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)
11. [A troubleshooting playbook: CPU spikes, slow leaks and peak-hour OOM](#11-a-troubleshooting-playbook-cpu-spikes-slow-leaks-and-peak-hour-oom)
- [Summary](#summary)
- [Question bank](#question-bank)
- [Hands-on exercises](#hands-on-exercises)
- [Check your understanding](#check-your-understanding)
- [Connections](#connections)

## 1. How the JVM runs your code: the interpreter, C1, C2 and tiered compilation
<!-- ledger: core-java-240-01-11 -->
### The problem it solves

A checkout service is redeployed at noon. For the first minute, every new pod answers slowly: the p99 latency of young pods is many times that of pods that have been up for an hour, although the code, the data and the hardware are the same. Nothing is wrong with the code. The new JVMs are running it in the interpreter, one bytecode instruction at a time, and are compiling the busiest methods to machine code in the background, a few at a time, while the traffic arrives.

The same mechanism fools people in the other direction. A developer times a new parsing method in a loop of three iterations, sees it run faster than the old one, and ships it; in production, where both versions would have been compiled by an optimizing compiler, the difference is gone or reversed. Both stories come from not knowing *when* Java code becomes machine code, and *which* machine code it becomes.

The lab shows it directly. A small static method called two million times appears three times in `-XX:+PrintCompilation` within a few milliseconds: compiled at tier 3 (C1 with profiling), compiled again at tier 4 (C2), and the tier-3 version retired with "made not entrant: not used" [Lab: TieredCompilationTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s01/TieredCompilationTest.java). Run the same probe's long loop with `-Xint`, which turns the compilers off, and it prints the same result but took 1,580 ms against 148 ms with the default mixed mode (wall time of the whole child JVM, two runs each, 2026-12-11; the test asserts only that the result is identical) [Lab: TieredCompilationTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s01/TieredCompilationTest.java).

### Mental model

Think of a new employee in a warehouse who receives a binder of written procedures. On day one they follow every procedure line by line, slowly but correctly, and keep a tally of which procedures they perform most often and which steps usually apply. When a procedure has been done a few hundred times, a colleague writes it on a quick reference card: faster, still with room for the tally marks. When the tallies show that a procedure is done thousands of times, and always with the same box sizes and the same destinations, an expert builds a dedicated machine for it, tuned to exactly those cases. If one day a box arrives that the machine was never built for, the employee goes back to the binder for that box, and the expert later builds a better machine.

The binder is the **interpreter**, which executes bytecode directly. The tally is the **profile**: invocation counters, loop counters (back-edges) and records of which branches were taken and which classes were seen. The reference card is **C1**, the first JIT compiler: it compiles quickly and optimizes lightly. The dedicated machine is **C2**, the optimizing JIT compiler: it compiles slowly and optimizes aggressively, using the profile to bet on what usually happens. Running through these stages is **tiered compilation**, and the place where compiled machine code is stored is the **code cache** (a native memory area outside the heap, [08 §1](08-jvm-memory-and-class-loading.md#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory)). Going back to the binder when a bet fails is **deoptimization**, which [§2](#2-what-the-jit-does-inlining-devirtualization-intrinsics-and-deoptimization) covers.

```mermaid
flowchart LR
    BC["bytecode (class file)"] --> I["tier 0: interpreter (counts and profiles)"]
    I -- "a few hundred calls" --> C1["tier 3: C1 with full profiling"]
    C1 -- "thousands of calls, profile ready" --> C2["tier 4: C2, profile-guided"]
    C1 -. "trivial method" .-> T1["tier 1: C1, no profiling"]
    C2 -. "a speculation fails (§2)" .-> I
    C1 --> CC[("code cache")]
    C2 --> CC
    T1 --> CC
```

What to notice: the program never waits for a compiler. It keeps running at whatever tier the method has reached while the next tier is compiled beside it, and C2 can only start once the interpreter and C1 have collected the profile it optimizes for.

### How it actually works

**What the specification asks for, and what it leaves open.** The JVMS defines the class-file format and what each instruction does, and nothing about how an implementation executes it: "any internal optimization of the Java Virtual Machine instructions (for example, translating them into machine code) are left to the discretion of the implementor" [Doc: JVMS 25 ch. 2](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html). §2.13 names the options explicitly, including "translating Java Virtual Machine code at load-time or during execution into the native instruction set of the host CPU (sometimes referred to as just-in-time, or JIT, code generation)" [Doc: JVMS 25 §2.13](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.13). Everything below is therefore HotSpot's design (the JVM of OpenJDK, which the lab's Temurin build ships) and may differ in another JVM.

**The interpreter.** HotSpot's interpreter is a *template interpreter*: "a template is assigned to each bytecode which can be used to generate the bytecode's implementation", so at start-up the JVM generates a small piece of machine code per bytecode and dispatches from one to the next [Src: HotSpot jdk-25-ga, templateTable.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/interpreter/templateTable.hpp). The interpreter also keeps an invocation counter and a back-edge counter per method (a back-edge is a jump to an earlier instruction, the end of a loop iteration), and HotSpot stores detailed profiling information in a per-method `MethodData` object [Src: HotSpot jdk-25-ga, compilationPolicy.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compilationPolicy.hpp).

**Five execution levels.** The tiered policy in HotSpot 25 defines these levels [Src: HotSpot jdk-25-ga, compilationPolicy.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compilationPolicy.hpp):

| Level | What runs | Profiling |
|---|---|---|
| 0 | interpreter | counters, and full profiling when the policy asks for it |
| 1 | C1 with full optimization | none |
| 2 | C1 | invocation and back-edge counters only |
| 3 | C1 | full profiling (level 2 plus branches, types and the rest of the `MethodData`) |
| 4 | C2, "full profile guided optimization" | none |

All rows: [Src: HotSpot jdk-25-ga, compilationPolicy.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compilationPolicy.hpp).

The HotSpot glossary calls C1 a "fast, lightly optimizing bytecode compiler" and C2 a "highly optimizing bytecode compiler" [Doc: HotSpot glossary](https://openjdk.org/groups/hotspot/docs/HotSpotGlossary.html). The usual path is 0 → 3 → 4: profile cheaply in C1 code, then hand the profile to C2. The policy deviates for three reasons the same source comment gives. If the C2 queue is long, a method goes to level 2 first, because level 2 "is generally faster than level 3 by about 30%" and the method would otherwise sit in slower profiling code while it waits for C2. If, after its first C1 compilation, a method turns out to be trivial, it is compiled at level 1 and stays there, because C2 would produce the same code. And if C1 is busy, profiling can start in the interpreter at level 0 [Src: HotSpot jdk-25-ga, compilationPolicy.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compilationPolicy.hpp). In the lab, a 6-byte static method took the usual path: tier 3, then tier 4, then the tier-3 code was made not entrant [Lab: TieredCompilationTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s01/TieredCompilationTest.java).

**When a method becomes hot.** A method moves from level 0 to level 3 when the predicate `i > Tier3InvocationThreshold * s || (i > Tier3MinInvocationThreshold * s && i + b > Tier3CompileThreshold * s)` holds, where `i` is invocations, `b` back-edges and `s` a scaling coefficient; the same form with the `Tier4…` flags controls 3 → 4 [Src: HotSpot jdk-25-ga, compilationPolicy.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compilationPolicy.hpp). The defaults are 200, 100 and 2,000 for tier 3 and 5,000, 600 and 15,000 for tier 4 [Src: HotSpot jdk-25-ga, compiler_globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compiler_globals.hpp). The coefficient is `s = queue_size / (LoadFeedback * compiler_count) + 1`, so the thresholds rise as a compiler's queue grows: under a burst of new code the JVM deliberately compiles less eagerly. Counters are also read only at every *n*-th increment (`Tier?InvokeNotifyFreqLog`), so the numbers are a policy, not an exact count [Src: HotSpot jdk-25-ga, compilationPolicy.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compilationPolicy.hpp). The practical reading: a method that runs a few hundred times gets C1 code, one that runs tens of thousands of times gets C2 code, and most of an application's methods never run often enough to be compiled at all.

**Compilation happens in the background.** A hot method is put on a compile queue and the calling thread continues in its current tier; `-XX:+BackgroundCompilation` is on by default, and turning it off (`-Xbatch`) makes the caller wait [Doc: java 25 man page, advanced JIT options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-jit-compiler-options-for-java). The queues are priority queues ordered by each method's recent event rate, which also lets the policy drop methods that stopped being used while they waited [Src: HotSpot jdk-25-ga, compilationPolicy.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compilationPolicy.hpp). Dedicated compiler threads drain them. On a 64-bit JVM with tiered compilation, HotSpot sizes the pool as `log2(n) × log2(log2(n)) × 3/2` for `n` processors, never below 2, and gives a third of the threads to C1 and the rest to C2 [Src: HotSpot jdk-25-ga, compilationPolicy.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compilationPolicy.cpp). `-XX:+PrintFlagsFinal` agrees with that formula for 1, 2, 4, 8, 16 and 32 processors: `CICompilerCount` is 2, 2, 3, 4, 12 and 15, marked `{ergonomic}` [Lab: CompilerThreadsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s01/CompilerThreadsTest.java). `-XX:+UseDynamicNumberOfCompilerThreads`, on by default, creates those threads only as they are needed, up to that limit [Doc: java 25 man page, advanced JIT options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-jit-compiler-options-for-java).

**On-stack replacement.** Counting invocations does not help a method that is called once and then loops for a long time, such as a batch job's `main`. For that case the back-edge counter has its own threshold (`Tier3BackEdgeThreshold` 60,000, `Tier4BackEdgeThreshold` 40,000) [Src: HotSpot jdk-25-ga, compiler_globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compiler_globals.hpp), and crossing it triggers an **on-stack replacement (OSR)** compilation: a version of the method whose entry point is the loop header, so the running call can jump from its interpreter frame into compiled code mid-loop. `PrintCompilation` marks such a compilation with `%` and the bytecode index of the loop (`@ 4`) [Src: HotSpot jdk-25-ga, compileTask.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compileTask.cpp). In the lab, a single call that loops 100 million times is compiled with OSR at tier 3 and then at tier 4 [Lab: TieredCompilationTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s01/TieredCompilationTest.java).

**The code cache.** Compiled methods (HotSpot calls them *nmethods*), the interpreter's generated code, adapters between interpreted and compiled calling conventions and runtime stubs all live in the code cache [Src: HotSpot jdk-25-ga, codeCache.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/code/codeCache.hpp). Since Java 9 it is segmented into three code heaps, non-method code, profiled code (levels 2 and 3) and non-profiled code (levels 1 and 4, and native wrappers), so that short-lived profiled code and long-lived optimized code do not fragment each other [Doc: JEP 197](https://openjdk.org/jeps/197) [Src: HotSpot jdk-25-ga, codeCache.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/code/codeCache.hpp). The man page gives the default maximum as 240 MB, and 48 MB with tiered compilation disabled, and enables segmentation by default when tiered compilation is on and the reserved size is at least 240 MB [Doc: java 25 man page, advanced JIT options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-jit-compiler-options-for-java). In the lab, the default JVM reserves 251,662,336 bytes (240 MiB plus one 4 KiB page) and `-XX:+PrintCodeCache` lists the three heaps `'non-profiled nmethods'`, `'profiled nmethods'` and `'non-nmethods'`; with `-XX:TieredStopAtLevel=1` (C1 only) it reserves 48 MiB in one unsegmented heap [Lab: CodeCacheTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s01/CodeCacheTest.java). When a higher tier replaces a method, or when a speculation fails, the old nmethod is *made not entrant*: new calls no longer enter it, and its space is reclaimed later [Src: HotSpot jdk-25-ga, nmethod.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/code/nmethod.cpp).

**Reading `-XX:+PrintCompilation`.** Each line is printed by `CompileTask::print_impl` [Src: HotSpot jdk-25-ga, compileTask.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compileTask.cpp):

```text
     20    3       3       Probe::work (6 bytes)
     23    5 %     4       Probe::loop @ 4 (26 bytes)
     20    3       3       Probe::work (6 bytes)   made not entrant: not used
```

- **First column**: milliseconds since the JVM started.
- **Second column**: the compile id. A retirement line repeats the id of the compilation it retires, which is how the third line points back at the first.
- **Five attribute columns**: `%` an OSR compilation, `s` a `synchronized` method, `!` a method with an exception handler, `b` a blocking compilation (the caller waited), `n` a native method's wrapper.
- **The tier** (0 to 4), printed only when tiered compilation is on.
- **The method**, with `@ <bci>` for an OSR compilation, and its bytecode size, or `(native)`.
- **A message**, when there is one: `made not entrant: <reason>` for retired code [Src: HotSpot jdk-25-ga, nmethod.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/code/nmethod.cpp), `COMPILE SKIPPED: <reason>` when a compiler gave up [Src: HotSpot jdk-25-ga, compileBroker.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compileBroker.cpp).

The same events go to unified logging under the `jit+compilation` tag at info level, so `-Xlog:jit+compilation=info:file=jit.log` writes them to a file with the usual decorations instead of mixing them into standard output [Src: HotSpot jdk-25-ga, compileTask.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compileTask.cpp) [Lab: TieredCompilationTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s01/TieredCompilationTest.java). The man page documents `-XX:+PrintCompilation` as diagnostic output that "lets you to see which methods actually get compiled" [Doc: java 25 man page, advanced JIT options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-jit-compiler-options-for-java).

**The switches, and what they are for.**

| Option | Effect | Use |
|---|---|---|
| `-Xmixed` (default) | interpret, compile hot methods | production |
| `-Xint` | interpreter only; `UseCompiler` false, `CICompilerCount` 0 | ruling the JIT out while diagnosing |
| `-Xcomp` | compile every method on first call | the man page: "Testing mode to exercise JIT compilers. This option should not be used in production environments." |
| `-XX:TieredStopAtLevel=1` | C1 only, no profiling; 48 MiB unsegmented code cache | short-lived tools and very small JVMs, measured first |
| `-XX:-TieredCompilation` | C2 only after the interpreter; 48 MiB code cache | comparing behavior without C1 |

Rows: `-Xmixed`, `-Xint`, `-Xcomp` [Doc: java 25 man page, extra options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#extra-options-for-java); flag values for `-Xint`, `TieredStopAtLevel=1` and the code cache sizes [Lab: CodeCacheTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s01/CodeCacheTest.java); `TieredStopAtLevel` (range 0 to 4, default 4) [Src: HotSpot jdk-25-ga, compiler_globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compiler_globals.hpp); `-XX:-TieredCompilation` 48 MB [Doc: java 25 man page, advanced JIT options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-jit-compiler-options-for-java). In the lab, with `TieredStopAtLevel=1` the hot method appears only at tier 1, and with `-Xint` it never appears [Lab: TieredCompilationTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s01/TieredCompilationTest.java).

### Code

The approach: watch the tiers instead of guessing them. A probe runs in a child JVM with `-XX:+PrintCompilation`, `-XX:CompileOnly` limits the output to one method, and a small parser turns each line into a record that a test, or a script over a production log, can filter.

1. Write a probe with two ways to get hot: many short calls (the invocation counter) and one long loop (the back-edge counter).
2. Start it in a fresh JVM with the flags under test, because tier decisions are fixed per JVM and must not depend on the test JVM's own history.
3. Parse every line of the output; keep the lines for the probe's method.
4. Assert the invariant (the order of installed tiers, the presence of an OSR line), never a timestamp or a compile id, because both change from run to run.

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m10/s01/TieredProbe.java
    static int square(int x) {
        return x * x + 1;
    }

    static long mixLoop(int iterations) {
        long state = 0;
        for (int i = 0; i < iterations; i++) {
            state += i ^ (state >>> 3);
        }
        return state;
    }
```

The parser follows the column layout of `CompileTask::print_impl` and treats a retirement and a failed attempt as messages on a line, not as new code:

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m10/s01/CompilationLine.java
public record CompilationLine(
        int compileId, Set<Attribute> attributes, int tier, String method, int osrBci, String message) {

    private static final Pattern LINE = Pattern.compile("^\\s*\\d+\\s+(\\d+) ([% ][s ][! ][b ][n ]) (?:([0-4]) )?\\s+"
            + "(\\S+)(?: @ (\\d+))? \\((?:\\d+ bytes|native)\\)\\s*(.*)$");

    public static Optional<CompilationLine> parse(String line) {
        Matcher matcher = LINE.matcher(line);
        if (!matcher.matches()) {
            return Optional.empty();
        }
        return Optional.of(new CompilationLine(
                Integer.parseInt(matcher.group(1)),
                Attribute.fromColumns(matcher.group(2)),
                intOr(matcher.group(3), NO_TIER),
                matcher.group(4),
                intOr(matcher.group(5), NO_OSR),
                matcher.group(6)));
    }

    // A line that installed new code: neither a retirement nor a failed attempt.
    public boolean installedCode() {
        return !madeNotEntrant() && !compileSkipped();
    }
}
```

The test asserts the permitted paths through the tiers and that every C1 version was retired once the C2 code was installed. It accepts a tier-2 start because a full lab build, with other test JVMs loading every core, once printed tier 2 then tier 4 for the same method (and loaded manual runs did so in 2 of 5, 2026-12-13). That is a fourth deviation, not in the comment above: when a C1 compiler thread finally picks a queued tier-3 task and finds that the profile the interpreter collected meanwhile already meets the tier-4 thresholds, `CompilationPolicy::select_task` compiles it at level 2 instead, since full profiling would add nothing [Src: HotSpot jdk-25-ga, compilationPolicy.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compilationPolicy.cpp). The lesson for reading `PrintCompilation` output in production is the same: the tiers a method passes through depend on how busy the compilers are, so compare paths only between runs under similar load.

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m10/s01/TieredCompilationTest.java
    // Usually 3 then 4. On a loaded machine C1 may pick the queued tier-3 task up only after the interpreter has
    // profiled the method, and then compiles it at tier 2 (CompilationPolicy::select_task), so 2 then 4 (or 2, 3, 4)
    // is also permitted. What never changes: C2 code comes last and every C1 version is retired.
    @Test
    @DisplayName("M10 §1 · a hot method is compiled by C1 (tier 3, or tier 2 when C1 is late) and then at tier 4,"
            + " which retires the C1 code")
    void hotMethod_goesFromC1ToTier4() throws Exception {
        List<CompilationLine> lines = compilations("calls", SQUARE, List.of());

        List<Integer> compiledTiers = lines.stream()
                .filter(CompilationLine::installedCode)
                .map(CompilationLine::tier)
                .toList();
        assertThat(compiledTiers).isIn(List.of(3, 4), List.of(2, 4), List.of(2, 3, 4));
        assertThat(lines)
                .filteredOn(CompilationLine::madeNotEntrant)
                .extracting(CompilationLine::tier)
                .containsExactlyElementsOf(compiledTiers.subList(0, compiledTiers.size() - 1));
    }
```

What the two probes printed in one run (2026-12-11; package names shortened). The loop is compiled with OSR at tier 3, the whole method at tier 3, then OSR at tier 4; the two other retirements, "OSR invalidation of lower level" and "uncommon trap", are the deoptimization story of [§2](#2-what-the-jit-does-inlining-devirtualization-intrinsics-and-deoptimization):

```text
     23    3       3       TieredProbe::square (6 bytes)
     23    4       4       TieredProbe::square (6 bytes)
     24    3       3       TieredProbe::square (6 bytes)   made not entrant: not used
     24    3 %     3       TieredProbe::mixLoop @ 4 (26 bytes)
     25    4       3       TieredProbe::mixLoop (26 bytes)
     25    5 %     4       TieredProbe::mixLoop @ 4 (26 bytes)
     28    3 %     3       TieredProbe::mixLoop @ 4 (26 bytes)   made not entrant: OSR invalidation of lower level
    132    5 %     4       TieredProbe::mixLoop @ 4 (26 bytes)   made not entrant: uncommon trap
```

On a running service, the equivalent evidence comes from flags and `jcmd` commands documented for JDK 25 (the `java` and `jcmd` man pages); [§5](#5-the-diagnostic-command-line-tools-jcmd-jstack-jmap-jstat-and-jinfo) covers `jcmd` itself:

```bash
# Log every compilation to a rotated file, with uptime decorations (staging or an incident run: it is verbose)
java -Xlog:jit+compilation=info:file=jit.log:uptime:filecount=5,filesize=20m -jar app.jar
# Code cache layout, use per code heap, and whether compilation is enabled
jcmd <pid> Compiler.codecache
# What is waiting to be compiled right now (a long queue during warm-up is normal)
jcmd <pid> Compiler.queue
```

### Failure modes and operations

- **The code cache fills up.** When an allocation in the code cache fails, HotSpot stops new compilations, logs "Code cache is full - disabling compilation", and prints "CodeCache is full. Compiler has been disabled." with the flag to raise; with a segmented cache the message names the full heap, for example "CodeHeap 'non-profiled nmethods' is full", and the flag for that heap [Src: HotSpot jdk-25-ga, compileBroker.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compileBroker.cpp) [Src: HotSpot jdk-25-ga, codeCache.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/code/codeCache.cpp). Already compiled code keeps running; every method that becomes hot afterwards stays in the interpreter or at its current tier, so throughput erodes slowly instead of failing. With `-XX:+UseCodeCacheFlushing` (the default) the JVM later unloads cold compiled code and, if that frees memory, logs "Restarting compiler" and emits a `jdk.JITRestart` event [Src: HotSpot jdk-25-ga, codeCache.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/code/codeCache.cpp); when all compiled code is still in use, nothing can be freed. In the lab, generated classes kept hot fill a 3 MB code cache in about three seconds: the JVM prints both warnings and its summary ends with `Compilation: disabled (not enough contiguous free space left), stopped_count=1, restarted_count=0` [Lab: CodeCacheTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s01/CodeCacheTest.java). Load makes it worse in a specific way: code paths that only run at peak (rare branches, error handling, a second tenant's features) are the ones compiled last, so they find the cache full. Evidence: the warning in the JVM's standard output; `jcmd <pid> Compiler.codecache` ("Prints code cache layout and bounds", impact low) [Doc: jcmd 25 man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html); `-Xlog:codecache=debug` to see the heap state when the condition occurs [Doc: java 25 man page, Code Heap State Analytics](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#code-heap-state-analytics); the JFR events `jdk.CodeCacheFull` and `jdk.JITRestart`, both enabled in the default recording settings [Src: JDK 25, default.jfc](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.jfr/share/conf/jfr/default.jfc).
- **Compiler threads compete with request threads.** A JVM limited to 1 or 2 processors still has 2 compiler threads, one for C1 and one for C2 [Lab: CompilerThreadsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s01/CompilerThreadsTest.java) [Src: HotSpot jdk-25-ga, compilationPolicy.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compilationPolicy.cpp). During warm-up they want CPU at the same moment the first requests do, so on a small CPU limit warm-up is slower and the first requests slower still; the processor count the JVM sees comes from the container limit or `-XX:ActiveProcessorCount` ([09 §8](09-jvm-garbage-collection.md#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)). What reduces the effect is in [§3](#3-warm-up-and-start-up-class-data-sharing-and-the-ahead-of-time-cache) (warm-up, the ahead-of-time cache) and in giving the pod CPU headroom during start-up; lowering `-XX:CICompilerCount` trades the competition for a longer warm-up.
- **A compiler gives up, or never tries.** C2 can abandon a method, print `COMPILE SKIPPED: <reason>` under `PrintCompilation`, and mark it not compilable at that tier [Src: HotSpot jdk-25-ga, compileBroker.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compileBroker.cpp). In the lab, a generated 7,751-byte method that is one long dependent expression made C2 give up with "Out of stack space, increase MaxLabelRootDepth (retry at different tier)", and C1 then compiled it at tier 1, where it stays, without C2's optimizations [Lab: CodeCacheTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s01/CodeCacheTest.java). Above a size limit nothing is tried at all: with `DontCompileHugeMethods` (default `true`) HotSpot refuses to compile a method whose bytecode exceeds `HugeMethodLimit`, 8,000 bytes, a limit that product builds cannot change [Src: HotSpot jdk-25-ga, compiler_globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compiler_globals.hpp) [Src: HotSpot jdk-25-ga, compilationPolicy.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compilationPolicy.cpp). In the lab, the same generated method grown to 9,351 bytes was called 200,000 times and never appeared in `PrintCompilation`; with `-XX:-DontCompileHugeMethods` it was compiled [Lab: CodeCacheTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s01/CodeCacheTest.java). Generated code is where this happens in practice: parsers, template engines, mappers and big `switch` tables. Evidence: the method is hot in a CPU profile ([§6](#6-profiling-with-jdk-flight-recorder-and-mission-control)) and absent from the compilation log, or present only with `COMPILE SKIPPED`; the JFR event `jdk.CompilationFailure` exists but is off in the default settings [Src: JDK 25, default.jfc](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.jfr/share/conf/jfr/default.jfc).
- **Configuration, observability and deployment.** Every JIT flag is a start-up flag: `-XX:ReservedCodeCacheSize` (240 MB by default), the per-heap sizes `-XX:NonNMethodCodeHeapSize`, `-XX:ProfiledCodeHeapSize` and `-XX:NonProfiledCodeHeapSize`, `-XX:CICompilerCount` and `-XX:TieredStopAtLevel` [Doc: java 25 man page, advanced JIT options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-jit-compiler-options-for-java) [Src: HotSpot jdk-25-ga, compiler_globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compiler_globals.hpp). A deployment restarts the JVM with an empty code cache and an empty profile, so every rollout repeats the warm-up described at the start of this section; the deployment side of that is [§3](#3-warm-up-and-start-up-class-data-sharing-and-the-ahead-of-time-cache). A code cache flag copied from an old configuration is worth checking at each upgrade, because a framework or JDK upgrade that generates more code needs more space.

> [!IMPORTANT]
> **Production scenario: the service that got slower every week.** *As the interviewer frames it:* "A pricing service has been stable for years. Since a framework upgrade, CPU use climbs slowly after each deploy and p99 latency drifts up over several days; a restart fixes it for a while. Heap, GC pauses and thread counts look normal. What do you check?"
> **Reasoning.** A slow, monotonic loss of throughput that a restart resets, with healthy GC, points at something that only accumulates: here, compiled code. The first evidence is cheap: search the JVM's standard output for "CodeCache is full. Compiler has been disabled." (or "CodeHeap '…' is full") and run `jcmd <pid> Compiler.codecache`, whose last lines say whether compilation is `enabled` or `disabled` and show `max_used` against `size` [Src: HotSpot jdk-25-ga, codeCache.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/code/codeCache.cpp) [Lab: CodeCacheTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s01/CodeCacheTest.java); a JFR recording with default settings has `jdk.CodeCacheFull` events [Src: JDK 25, default.jfc](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.jfr/share/conf/jfr/default.jfc). In this incident the launch script still carries `-XX:ReservedCodeCacheSize=64m` from an old tuning exercise, and the upgraded framework generates more classes; once the cache is full, every method that becomes hot later (the rarely used pricing rules first reached days after the deploy) runs in the interpreter, which in the lab was about ten times slower on a simple loop [Lab: TieredCompilationTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s01/TieredCompilationTest.java). The fix is to remove the old flag (240 MB is the default with tiered compilation [Doc: java 25 man page, advanced JIT options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-jit-compiler-options-for-java)) or to size it from the measured `max_used` with headroom, then confirm that `max_used` stays well below `size` across a full business cycle. Prevention: alert on the warning text in logs and on `jdk.CodeCacheFull`, and review JVM flags at every framework or JDK upgrade.

> [!NOTE]
> **Framework vs language.** Here, the JVMS vs HotSpot. The JVMS defines what each bytecode instruction does and leaves "translating them into machine code" to the implementor [Doc: JVMS 25 ch. 2](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html), naming JIT code generation as one option among several [Doc: JVMS 25 §2.13](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.13). The interpreter design, the C1 and C2 compilers, the five levels, the thresholds, OSR, the code cache and every flag and message above are HotSpot's [Src: HotSpot jdk-25-ga, compilationPolicy.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compilationPolicy.hpp). A program's results cannot depend on them; only its speed and its memory footprint can.

> [!NOTE]
> **Version notes.** Java 8: tiered compilation is already on by default in the server VM (`-XX:-TieredCompilation` "Disables the use of tiered compilation. By default, this option is enabled."), the code cache defaults to 240 MB (48 MB without tiered), and `-XX:CompileThreshold` (10,000 invocations for the server JVM) "is ignored when tiered compilation is enabled" [Doc: java 8 man page](https://docs.oracle.com/javase/8/docs/technotes/tools/unix/java.html). Java 9: segmented code cache [Final since Java 9, JEP 197] [Doc: JEP 197](https://openjdk.org/jeps/197); Compiler Control, method-specific compiler directives through `-XX:CompilerDirectivesFile` or `jcmd` [Final since Java 9, JEP 165] [Doc: JEP 165](https://openjdk.org/jeps/165); ahead-of-time compilation with `jaotc`, "experimental and not supported in JDK 9" [Doc: JEP 295](https://openjdk.org/jeps/295). Java 10: Graal as an experimental Java-based JIT compiler on Linux/x64 [Doc: JEP 317](https://openjdk.org/jeps/317). Java 17: both `jaotc` and the Graal JIT [Removed in Java 17], keeping the experimental JVMCI compiler interface [Doc: JEP 410](https://openjdk.org/jeps/410). Java 28 (not an LTS release): ahead-of-time code compilation stores native code from a training run in the AOT cache (JEP 544, status "Completed" on 2026-12-11) [Doc: JEP 544](https://openjdk.org/jeps/544); Java 25's AOT cache stores loaded classes and profiles, not code ([§3](#3-warm-up-and-start-up-class-data-sharing-and-the-ahead-of-time-cache)).

### Best practices and anti-patterns

- Do keep the default tiered compilation, because C2's optimizations are only as good as the profile collected in the interpreter and at tier 3, and the policy already adapts its thresholds to compiler load [Src: HotSpot jdk-25-ga, compilationPolicy.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compilationPolicy.hpp).
- Do not run production with `-Xint` or `-Xcomp`, because `-Xint` removes the JIT entirely (about ten times slower on the lab's loop [Lab: TieredCompilationTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s01/TieredCompilationTest.java)) and `-Xcomp` is a testing mode the man page says "should not be used in production environments" [Doc: java 25 man page, extra options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#extra-options-for-java). Use `-Xint` only to test whether a problem goes away without the JIT.
- Do watch the code cache as a resource, with `jcmd <pid> Compiler.codecache` and the `jdk.CodeCacheFull` JFR event, because a full cache degrades throughput silently instead of failing [Lab: CodeCacheTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s01/CodeCacheTest.java) [Src: JDK 25, default.jfc](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.jfr/share/conf/jfr/default.jfc).
- Do not set `-XX:ReservedCodeCacheSize` below the default without a measurement of `max_used` under a full business cycle, because code that becomes hot late finds no room, and below 240 MB the cache also stops being segmented [Doc: java 25 man page, advanced JIT options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-jit-compiler-options-for-java).
- Do keep hot methods, including generated ones, under 8,000 bytes of bytecode (check with `javap -c`), because larger methods are never compiled while `DontCompileHugeMethods` is on [Lab: CodeCacheTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s01/CodeCacheTest.java). Do not switch that flag off as a fix, because a huge method that does compile can still be abandoned by C2, as the lab's 7,751-byte method was.
- Do log compilations to a file (`-Xlog:jit+compilation=info:file=…`) in a staging or incident run rather than enabling `-XX:+PrintCompilation` on standard output, because unified logging adds decorations and rotation and keeps the JIT's output out of application logs [Lab: TieredCompilationTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s01/TieredCompilationTest.java) [Doc: java 25 man page, unified logging](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#enable-logging-with-the-jvm-unified-logging-framework).
- Do budget CPU for the compiler threads during start-up, because even a 1-processor JVM runs 2 of them [Lab: CompilerThreadsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s01/CompilerThreadsTest.java) and they compete with the first requests.

The JIT has no security dimension of its own: the diagnostic commands above that can change a running JVM (`jcmd`, compiler directives) are covered with access control in [§5](#5-the-diagnostic-command-line-tools-jcmd-jstack-jmap-jstat-and-jinfo).

### Misconceptions and traps

- *"Java is interpreted, so it is slow."* Only cold code is interpreted; hot methods run as machine code compiled by C2 with the program's own profile, and in the lab the interpreter-only run of a simple loop was about ten times slower than the default [Lab: TieredCompilationTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s01/TieredCompilationTest.java). What is real is the cost of getting there: start-up and warm-up ([§3](#3-warm-up-and-start-up-class-data-sharing-and-the-ahead-of-time-cache)). The myth survives because the interpreter is the first thing that runs, and short programs, demos and the first requests after a deploy never leave it.
- *"The JIT compiles the application at start-up."* HotSpot compiles one method at a time, when its counters cross thresholds of hundreds to thousands of calls, in background threads [Src: HotSpot jdk-25-ga, compilationPolicy.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compilationPolicy.hpp); most methods are never compiled. The myth comes from ahead-of-time compilers in other languages and from `-Xcomp`, which does compile every method on first call and is a testing mode [Doc: java 25 man page, extra options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#extra-options-for-java).
- *"Every hot method ends up as C2 code."* A method over 8,000 bytecode bytes is never compiled, and a method C2 gives up on stays at tier 1 [Lab: CodeCacheTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s01/CodeCacheTest.java); a trivial method is also deliberately left at tier 1 [Src: HotSpot jdk-25-ga, compilationPolicy.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compilationPolicy.hpp). The myth survives because nobody reads `PrintCompilation` until something is slow.
- *"`-Xint` or `-XX:TieredStopAtLevel=1` is a performance setting."* `-Xint` is a diagnostic switch. `TieredStopAtLevel=1` removes C2 and profiling: the JVM compiles less and reserves a smaller code cache [Lab: CodeCacheTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s01/CodeCacheTest.java), but hot code never gets the profile-guided level-4 code [Src: HotSpot jdk-25-ga, compilationPolicy.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compilationPolicy.hpp), so it trades peak throughput for less compilation work. Measure before using it for anything long-lived. The myth has a real ancestor: HotSpot still has a "Client VM emulation" mode for small machines, which "only uses the C1 JIT compiler, a 32Mb CodeCache and the Serial GC" [Doc: java 25 man page, advanced runtime options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-runtime-options-for-java).
- *"Once compiled, a method's code is final."* Compiled code is replaced and retired all the time: the tier-3 version is made not entrant as soon as the tier-4 version exists, OSR versions are invalidated, and a failed speculation sends execution back to the interpreter [Lab: TieredCompilationTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s01/TieredCompilationTest.java) ([§2](#2-what-the-jit-does-inlining-devirtualization-intrinsics-and-deoptimization)). The myth comes from treating the JIT like a static compiler that runs once.

Questions that drill this section: [Q10.01](#q10-01), [Q10.02](#q10-02), [Q10.05](#q10-05), [Q10.06](#q10-06).

## 2. What the JIT does: inlining, devirtualization, intrinsics and deoptimization
### The problem it solves

A payment service calls `fees.calculate(order)` through a `FeeCalculator` interface on every request. For two years there is one implementation, and the call never shows up in a profile. Then a plugin system arrives with two more calculators for new markets, and after the next deploy the same call site appears among the hottest frames of the CPU profile, although no line of the calling code changed. In another service, a hot validation method runs at full speed for hours and then, each time a rare error path runs, its latency jumps for a while before it recovers.

Both stories are the same mechanism. C2 does not compile the code you wrote; it compiles what the profile says usually happens: one receiver class at this call, never this branch, this method small enough to copy into its caller. When the profile stays true, those bets remove calls, checks and allocations. When it stops being true, the call site is compiled the slow, general way, or the compiled code is thrown away and execution falls back to the interpreter. In the lab, an interface call site that saw one or two receiver classes had their methods copied into the caller, while three classes in equal shares left an ordinary virtual call [Lab: DevirtualizationTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s02/DevirtualizationTest.java), and taking a branch that had never been taken discarded the compiled method on the spot [Lab: DeoptimizationTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s02/DeoptimizationTest.java).

### Mental model

Go back to the warehouse of [§1](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation). The expert who builds the dedicated machine looks at the tallies and makes bets: "every box so far went to the same three shelves, so the machine will only know those three"; "the fragile-goods step was never needed, so the machine leaves it out and keeps a red button for that case". The machine is faster because it does less. When a box arrives for a fourth shelf, or a fragile box comes along, someone presses the red button: the box goes back to the employee with the binder, the tally gets a new mark, and later the expert builds a new machine that knows about the new case.

In HotSpot terms, the bets are **speculative optimizations** made from the profile; the red button is an **uncommon trap**, a call that C2 places on every path it assumed would not run; pressing it is **deoptimization**: the compiled frame is turned back into interpreter frames and execution continues in the interpreter at the same bytecode, with the same values. The most important bet is **inlining**, copying a callee's body into its caller, because only code C2 can see in one piece can be optimized as a whole. Turning a virtual call into a direct, inlinable one is **devirtualization**.

```mermaid
sequenceDiagram
    participant I as Interpreter and C1 (profile)
    participant C2 as C2 compiler
    participant Code as Compiled code
    I->>C2: hot method, branch never taken, one receiver class
    C2->>Code: install code with an uncommon trap on the unexpected paths
    Note over Code: hot calls run fast
    Code->>Code: the unexpected branch is taken
    Code->>I: uncommon trap: frame rebuilt as interpreter frames
    Note over I: code made not entrant, profile updated
    I->>C2: hot again, with the new profile
    C2->>Code: recompiled, the branch is now real code
```

What to notice: the fast code is a bet on the profile, and losing the bet costs one deoptimization and a recompilation, never a wrong result.

### How it actually works

Everything in this section is HotSpot's design: the JVMS leaves how bytecode is executed to the implementor ([§1](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation)), so the flags, limits and messages below are HotSpot 25's and may differ in another JVM.

**Inlining, and why it comes first.** A call is a boundary for the optimizer: C2 cannot see what the callee does with an argument, so it must assume the worst. After inlining, the callee's code is part of the caller's graph, and constant folding, null-check and range-check elimination, escape analysis and loop optimizations can work across what used to be a call. Escape analysis is the clearest case, measured in [08 §3](08-jvm-memory-and-class-loading.md#3-allocation-tlabs-escape-analysis-and-scalar-replacement): a temporary object passed to an inlined method was never allocated, and the same object passed to a method kept out of line with `-XX:CompileCommand=dontinline` was allocated on every iteration [Lab: EscapeAnalysisTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s03/EscapeAnalysisTest.java). The man page describes `-XX:+Inline` as "enabled by default to increase performance" [Doc: java 25 man page, advanced JIT options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-jit-compiler-options-for-java).

**How C2 decides.** The size that counts is bytecode bytes (what `javap -c` shows), not source lines. A call site is *frequent* when it runs at least `InlineFrequencyRatio` (0.25) times per invocation of its caller; for a frequent site the limit is `FreqInlineSize`, otherwise `MaxInlineSize` [Src: HotSpot jdk-25-ga, bytecodeInfo.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/opto/bytecodeInfo.cpp) [Src: HotSpot jdk-25-ga, globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/globals.hpp). The man page gives the two limits as 35 bytes for "a cold method" and, for "a hot method", a platform-dependent value shown as 325 [Doc: java 25 man page, advanced JIT options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-jit-compiler-options-for-java); C2 also stops at `MaxInlineLevel` (15) nested calls and inlines a recursive call at most `MaxRecursiveInlineLevel` (1) deep [Src: HotSpot jdk-25-ga, c2_globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/opto/c2_globals.hpp). At a cold site, a callee that already has compiled code above a size derived from `InlineSmallCode` is refused as "already compiled into a medium method" [Src: HotSpot jdk-25-ga, bytecodeInfo.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/opto/bytecodeInfo.cpp). C1 has a simpler rule: one limit, `C1MaxInlineSize` (35), whatever the frequency [Src: HotSpot jdk-25-ga, c1_GraphBuilder.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/c1/c1_GraphBuilder.cpp) [Src: HotSpot jdk-25-ga, c1_globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/c1/c1_globals.hpp).

The decisions are visible with `-XX:+UnlockDiagnosticVMOptions -XX:+PrintInlining`; the man page says the flag "has to be used together with" the unlock flag [Doc: java 25 man page, advanced JIT options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-jit-compiler-options-for-java), and options it unlocks "are not supported" [Doc: java 25 man page, advanced options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-options-for-java). The two compilers word their decisions differently, which tells them apart in one log:

| Decision | C1 (tier 3) prints | C2 (tier 4) prints |
|---|---|---|
| small callee inlined | `inline` | `inline (hot)` |
| callee over the size limit | `failed to inline: callee is too large` | `failed to inline: hot method too big` (frequent site) or `failed to inline: too big` |
| intrinsic used | `intrinsic` | `(intrinsic)` |
| virtual call left as a call | `failed to inline: no static binding` | `failed to inline: virtual call` |

Rows: the message strings [Src: HotSpot jdk-25-ga, bytecodeInfo.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/opto/bytecodeInfo.cpp) [Src: HotSpot jdk-25-ga, doCall.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/opto/doCall.cpp) [Src: HotSpot jdk-25-ga, library_call.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/opto/library_call.cpp) [Src: HotSpot jdk-25-ga, c1_GraphBuilder.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/c1/c1_GraphBuilder.cpp). In the lab, an 8-byte callee and a 384-byte callee on the same hot path got every one of the first three rows: both compilers inlined the small one, both refused the large one, and both replaced `System.arraycopy` with an intrinsic [Lab: InliningTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s02/InliningTest.java); the last row is the probe of the next paragraph [Lab: DevirtualizationTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s02/DevirtualizationTest.java).

**Devirtualization from the type profile.** `invokevirtual` and `invokeinterface` select the method from the receiver's runtime class, which HotSpot implements with dispatch tables ([01 §8](01-java-oop-fundamentals.md#8-polymorphism-overloading-overriding-and-dispatch)); a call through a table cannot be inlined, because the target is unknown at compile time. The interpreter and tier-3 code record, per call site, up to `TypeProfileWidth` (2) receiver classes with a count each, and count every other class only as "polymorphic" [Src: HotSpot jdk-25-ga, globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/globals.hpp) [Src: HotSpot jdk-25-ga, ciMethod.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/ci/ciMethod.cpp). C2 reads that record [Src: HotSpot jdk-25-ga, doCall.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/opto/doCall.cpp):

- **Monomorphic** (one class seen): C2 emits a class check, inlines that class's method behind it, and puts an uncommon trap (reason `class_check`) on the other side of the check.
- **Bimorphic** (two classes): two class checks, both methods inlined when both are small enough, and a trap with reason `bimorphic` for any third class.
- **Megamorphic** (more classes than the profile can hold): an ordinary virtual call, unless one class accounts for at least `TypeProfileMajorReceiverPercent` (90%) of the calls, in which case that class's method is inlined behind a check and the rest go through a virtual call [Src: HotSpot jdk-25-ga, c2_globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/opto/c2_globals.hpp).

In the lab, the interface call `shape.area()` in a loop was compiled by C2 as `inline (hot)` of `Circle.area` when only circles had been seen, as `inline (hot)` of both `Circle.area` and `Square.area` with two classes, and as `failed to inline: virtual call` with three classes in equal shares; all three classes were loaded in every run, so only the profile differed [Lab: DevirtualizationTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s02/DevirtualizationTest.java). So "three implementations" is not what makes a call slow: three implementations that all run at the same call site are. A second interface with ten implementations costs nothing at a site where only one of them ever arrives.

**Class hierarchy analysis (CHA).** C2 does not always need a profile. If, among the classes loaded so far, a virtual method has exactly one implementation, or an interface exactly one implementor, C2 can bind the call directly and record a **dependency**: an assertion such as "this method is not overridden" or "this type has only one concrete subtype" stored with the compiled code. In HotSpot's own words, "compiled code which relies on such assertions must be discarded if they are overturned by changes in the runtime system", which the JVM expects to happen "very infrequently" [Src: HotSpot jdk-25-ga, dependencies.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/code/dependencies.hpp) [Src: HotSpot jdk-25-ga, doCall.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/opto/doCall.cpp). When a class load breaks a dependency, the JVM marks every dependent compiled method and makes it not entrant with the message "marked for deoptimization" [Src: HotSpot jdk-25-ga, codeCache.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/code/codeCache.cpp). In the lab, a non-`final` `Discount.apply` with no loaded subclass was inlined into its hot caller; loading a subclass, without ever calling it, invalidated the caller's C2 code at once, and no uncommon trap was involved [Lab: DeoptimizationTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s02/DeoptimizationTest.java). This is also why `final` is not a speed switch: a method with a single loaded implementation is already inlined, `final` or not; `final` only removes the possibility of the invalidation.

**Intrinsics.** Some JDK methods are never compiled from their bytecode. HotSpot keeps a list of *intrinsics*, methods it replaces with hand-written machine code or compiler IR, among them `System.arraycopy`, `Object.hashCode`, `System.nanoTime`, `Math.sqrt` and the Latin-1 `String` comparisons [Src: HotSpot jdk-25-ga, vmIntrinsics.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/classfile/vmIntrinsics.hpp). In the JDK sources such methods carry `@IntrinsicCandidate`, whose Javadoc says the method "may be (but is not guaranteed to be) intrinsified" and that the annotation "is internal to the Java libraries and is therefore not supposed to have any relevance for application code" [Src: JDK 25, IntrinsicCandidate.java](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/jdk/internal/vm/annotation/IntrinsicCandidate.java); `System.arraycopy` is one of them [Src: JDK 25, System.java](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/System.java). An intrinsic can be switched off with the diagnostic `-XX:DisableIntrinsic=<internal name>` [Src: HotSpot jdk-25-ga, globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/globals.hpp), a tool for isolating a suspected JIT bug, not for tuning. The practical consequence: a hand-written loop that copies an array is not faster than `System.arraycopy` or `Arrays.copyOf`, and is usually the slower choice.

**The rest of C2's toolbox, in one line each.** Escape analysis and scalar replacement remove allocations of objects that do not leave the compiled code ([08 §3](08-jvm-memory-and-class-loading.md#3-allocation-tlabs-escape-analysis-and-scalar-replacement)). On a *counted loop*, an `int`-indexed loop with a constant stride ([09 §9](09-jvm-garbage-collection.md#9-safepoints-and-time-to-safepoint) defines it and owns its safepoint side), C2 can unroll the body and eliminate array range checks by splitting the loop into pre-, main and post-loops so that the main loop runs without them [Src: HotSpot jdk-25-ga, loopTransform.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/opto/loopTransform.cpp). That is one reason an `int` index over an array is the shape the JIT handles best.

**Uncommon traps and deoptimization.** Where the profile says a path never runs (a branch never taken, a `null` never seen, an index never out of range, a class never seen at a call), C2 compiles no code for it, only an uncommon trap. Each trap carries a *reason* and an *action* [Src: HotSpot jdk-25-ga, deoptimization.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/deoptimization.hpp):

| Reason | Meaning in the HotSpot source |
|---|---|
| `unstable_if` | "a branch predicted always false was taken" |
| `class_check` | "saw unexpected object class" |
| `bimorphic` | "saw unexpected object class in bimorphic inlining" |
| `null_check` | "saw unexpected null or zero divisor" |
| `range_check` | "saw unexpected array index" |

| Action | Meaning in the HotSpot source |
|---|---|
| `none` | "just interpret, do not invalidate nmethod" |
| `maybe_recompile` | "recompile the nmethod; need not invalidate" |
| `reinterpret` | "invalidate the nmethod, reset IC, maybe recompile" |
| `make_not_entrant` | "invalidate the nmethod, recompile (probably)" |
| `make_not_compilable` | "invalidate the nmethod and do not compile" |

All rows: [Src: HotSpot jdk-25-ga, deoptimization.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/deoptimization.hpp). `IC` is an *inline cache*, the mechanism HotSpot uses for virtual calls that stay calls (`-XX:+UseInlineCaches`, "Use Inline Caches for virtual calls", on by default) [Src: HotSpot jdk-25-ga, globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/globals.hpp).

When a trap fires, "the top most compiler frame is converted into interpreter frames" [Src: HotSpot jdk-25-ga, deoptimization.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/deoptimization.hpp): one interpreter frame per inlined method, rebuilt from the debug information C2 recorded at that point, so the program continues at the same bytecode with the same local values. Then the action is applied. `maybe_recompile` "is the loosest, and allows the compiled code to stay around until enough traps are seen"; "the other actions cause immediate removal of the present code", which means making the compiled method not entrant with the message "uncommon trap" [Src: HotSpot jdk-25-ga, deoptimization.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/deoptimization.cpp). In the lab, `classify(int)` ran 200,000 times with non-negative input and was compiled at tier 4 with no code for the negative branch; the first negative input produced one `unstable_if` trap with action `reinterpret`, the tier-4 code was made not entrant, and the method went back through tier 3 to a new tier-4 compilation [Lab: DeoptimizationTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s02/DeoptimizationTest.java). A new receiver class at the monomorphic `shape.area()` site trapped with reason `class_check` and action `maybe_recompile`: the compiled code survived the first traps, was made not entrant after a few more (`PerBytecodeTrapLimit`, below), and was compiled again at tier 4 [Lab: DevirtualizationTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s02/DevirtualizationTest.java).

**Why deoptimization cannot loop forever.** The profile remembers traps. C2 checks, before emitting a trap, whether that reason has already trapped too often at that bytecode or in that method, and if so compiles the general code instead, for example a real virtual call in place of the class-check trap [Src: HotSpot jdk-25-ga, doCall.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/opto/doCall.cpp). The limits are `PerBytecodeTrapLimit` (4 traps of one kind at one bytecode), `PerMethodTrapLimit` (100 of one kind per method) and `PerMethodRecompilationCutoff` (400): "after recompiling N times, stay in the interpreter" [Src: HotSpot jdk-25-ga, globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/globals.hpp). The design trades a few expensive surprises for fast code the rest of the time, and caps the surprises.

**Reading the evidence.** `-Xlog:deoptimization=debug` writes one line per trap, with the compile id, `osr` for OSR code, the tier, the method with its signature, `trap_bci`, the reason and the action [Src: HotSpot jdk-25-ga, deoptimization.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/deoptimization.cpp). JDK Flight Recorder records the same trap as a `jdk.Deoptimization` event with the method, line number, bytecode index, instruction, reason and action, and the event is enabled in the default recording settings [Src: JDK 25, default.jfc](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.jfr/share/conf/jfr/default.jfc); in the lab, a recording around the `classify` trap contained an event for `classify` with reason `unstable_if`, action `reinterpret`, instruction `ifge` and compiler `c2` [Lab: DeoptimizationTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s02/DeoptimizationTest.java). JFR itself is [§6](#6-profiling-with-jdk-flight-recorder-and-mission-control).

### Code

The approach: make each bet visible in a child JVM, one mechanism per probe. `-XX:CompileOnly` restricts compilation to the method under study, so every inlining decision and every trap in the output belongs to it; a parser turns the lines into records, and the tests assert the decision or the trap, never a timestamp, a compile id or a speed.

1. Write a probe whose profile you control: one call site fed with one, two or three receiver classes; one branch that is never taken until a marker line is printed; one class whose only subclass is loaded late.
2. Start a fresh JVM per case, because the profile and the compiled code live for the whole life of a JVM, and one case's history would leak into the next.
3. Run it with `-XX:+PrintCompilation`, and add `-XX:+UnlockDiagnosticVMOptions -XX:+PrintInlining` or `-Xlog:deoptimization=debug` depending on the bet.
4. Assert on the lines after the marker: the decision message, the trap reason and action, the "made not entrant" line and the next tier-4 compilation.

The probe's call site is a plain interface call in a loop:

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m10/s02/CallSiteProbe.java
    interface Shape {
        double area();
    }

    static double total(Shape[] shapes) {
        double sum = 0;
        for (Shape shape : shapes) {
            sum += shape.area();
        }
        return sum;
    }
```

HotSpot 25 prints all attempts at one call site on one line, the later ones after `callee changed to` and followed by type-profile notes [Src: HotSpot jdk-25-ga, printinlining.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/opto/printinlining.cpp), so the parser splits a line into one decision per attempt and drops the notes:

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m10/s02/InliningDecision.java
    public static List<InliningDecision> parse(String line) {
        Matcher site = SITE.matcher(line);
        if (!site.matches()) {
            return List.of();
        }
        int bci = Integer.parseInt(site.group(1));
        List<InliningDecision> decisions = new ArrayList<>();
        for (String attempt : site.group(2).split(NEXT_ATTEMPT)) {
            Matcher matcher = ATTEMPT.matcher(attempt);
            String message = matcher.matches() ? decisionOnly(matcher.group(3)) : "";
            if (!message.isEmpty()) {
                decisions.add(new InliningDecision(bci, matcher.group(1), Integer.parseInt(matcher.group(2)), message));
            }
        }
        return decisions;
    }
```

The megamorphic case, and the trap when a new class reaches a monomorphic site. In `switch` mode the probe adds the other classes only once C2 code for `total` is in use, then keeps calling it until a new C2 compilation of `total` is in use; both waits poll `Compiler.codelist` through the `DiagnosticCommand` MBean and give up after 60 s, so a compile queue that lags on a busy machine cannot end the run before the recompilation [Lab: CallSiteProbe](../labs/jvm/src/test/java/dev/interview/jvm/m10/s02/CallSiteProbe.java). The failure message lists every line about `total` after the switch:

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m10/s02/DevirtualizationTest.java
    @Test
    @DisplayName("M10 §2 · a megamorphic call site: three receiver classes in equal shares leave a virtual call")
    void megamorphic_keepsAVirtualCall() throws Exception {
        List<String> output = run("3");

        assertThat(messagesFor(output, "Shape")).contains("failed to inline: virtual call");
        for (String shape : List.of("Circle", "Square", "Triangle")) {
            assertThat(messagesFor(output, shape)).doesNotContain(HOT_INLINE);
        }
    }

    @Test
    @DisplayName("M10 §2 · a new receiver class at a monomorphic site hits the class check: uncommon trap, then"
            + " recompilation")
    void newReceiverClass_trapsAndRecompiles() throws Exception {
        List<String> output = run("switch", "-Xlog:deoptimization=debug");
        List<String> afterSwitch = output.subList(output.indexOf("three classes from now on"), output.size());

        List<String> evidence = afterSwitch.stream()
                .filter(line -> line.contains("::total") || line.contains(".total("))
                .toList();

        assertThat(UncommonTrap.inMethod(afterSwitch, PROBE + ".total"))
                .as("traps and compilations of total() after the switch: %s", evidence)
                .isNotEmpty()
                .allSatisfy(trap -> assertThat(trap.reason()).isEqualTo("class_check"));
        assertThat(CompilationLine.forMethod(afterSwitch, TOTAL))
                .as("traps and compilations of total() after the switch: %s", evidence)
                .anySatisfy(line -> assertThat(line.message()).isEqualTo("made not entrant: uncommon trap"))
                .anySatisfy(line -> {
                    assertThat(line.installedCode()).isTrue();
                    assertThat(line.tier()).isEqualTo(4);
                });
    }
```

What C2 printed for the call site in three fresh JVMs, one, two and three receiver classes (one run each, 2026-12-11; package names shortened, type-profile notes cut):

```text
                              @ 27   CallSiteProbe$Circle::area (14 bytes)   inline (hot)
                              @ 27   CallSiteProbe$Circle::area (14 bytes)   inline (hot)   callee changed to  CallSiteProbe$Square::area (10 bytes)   inline (hot)
                              @ 27   CallSiteProbe$Shape::area (0 bytes)   failed to inline: virtual call
```

The branch that deoptimizes is an ordinary `if`:

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m10/s02/DeoptimizationProbe.java
    static int classify(int amount) {
        if (amount < 0) {
            return refund(amount);
        }
        return amount + 1;
    }
```

And its whole story in one run (2026-12-11; package names and addresses shortened): tier 3, tier 4, the trap, the retirement, and a new pass through tier 3 to tier 4:

```text
29    3       3       DeoptimizationProbe::classify (13 bytes)
29    4       4       DeoptimizationProbe::classify (13 bytes)
30    3       3       DeoptimizationProbe::classify (13 bytes)   made not entrant: not used
taking the rare branch
[0.038s][debug][deoptimization] cid=   4     level=4 DeoptimizationProbe.classify(I)I trap_bci=1 unstable_if reinterpret pc=0x… relative_pc=0x…40
37    4       4       DeoptimizationProbe::classify (13 bytes)   made not entrant: uncommon trap
37    5       3       DeoptimizationProbe::classify (13 bytes)
38    6       4       DeoptimizationProbe::classify (13 bytes)
38    5       3       DeoptimizationProbe::classify (13 bytes)   made not entrant: not used
```

On a running service the same evidence comes from start-up flags (the `java` man page) and from JFR ([§6](#6-profiling-with-jdk-flight-recorder-and-mission-control)):

```bash
# Inlining decisions of one method only (diagnostic flags; staging or an incident run)
java -XX:+UnlockDiagnosticVMOptions -XX:+PrintInlining -XX:CompileCommand=quiet \
     -XX:CompileOnly=com.example.pricing.PriceEngine::quote -jar app.jar
# Every uncommon trap, with reason and action, to a rotated file
java -Xlog:deoptimization=debug:file=deopt.log:uptime:filecount=5,filesize=20m -jar app.jar
# Deoptimization events from a recording taken with the default settings
jfr print --events jdk.Deoptimization recording.jfr
```

### Failure modes and operations

- **A call site turns megamorphic.** A hot call that used to see one or two classes starts seeing three or more in comparable shares: a plugin, a new market, a decorator or proxy added around one implementation, or a shared utility method that every module calls with its own types. C2 then compiles a virtual call and nothing behind it can be inlined, so the cost is not only the dispatch but every optimization the inlined body allowed, allocations removed by escape analysis included [Lab: DevirtualizationTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s02/DevirtualizationTest.java) [Lab: EscapeAnalysisTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s03/EscapeAnalysisTest.java). It hurts under load because it is per call: the extra cost multiplies with the request rate and shows up as CPU, not as errors. Evidence: the call site's own frame and its callees in a CPU profile ([§6](#6-profiling-with-jdk-flight-recorder-and-mission-control)), and `failed to inline: virtual call` for it under `PrintInlining`. A site dominated by one class (90% of the calls or more) keeps that class inlined [Src: HotSpot jdk-25-ga, doCall.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/opto/doCall.cpp), so the problem appears only when the mix is genuinely even.
- **Repeated deoptimization.** A method that keeps hitting traps runs in the interpreter between each trap and the next recompilation, and the compilations themselves use compiler-thread CPU. The per-bytecode and per-method limits stop the cycle eventually, and past `PerMethodRecompilationCutoff` (400) recompilations the method stays interpreted [Src: HotSpot jdk-25-ga, globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/globals.hpp). Evidence: many `jdk.Deoptimization` events for the same method in a recording (enabled by default [Src: JDK 25, default.jfc](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.jfr/share/conf/jfr/default.jfc)), or repeated "made not entrant: uncommon trap" lines for it in the compilation log; the reason field says which assumption keeps failing.
- **A warm-up that teaches the wrong profile.** Warm-up traffic that exercises only the happy path, one tenant or one payment type produces code that is perfect for the warm-up and traps on the first real request of another kind. In the lab, both kinds of surprise, a never-taken branch and a new receiver class, cost a trap, a stretch in the interpreter and a new compilation [Lab: DeoptimizationTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s02/DeoptimizationTest.java) [Lab: DevirtualizationTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s02/DevirtualizationTest.java). Each one is cheap, but a burst of them right after a deploy lands on top of the start-up cost of [§1](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation). Warm-up should replay a realistic mix ([§3](#3-warm-up-and-start-up-class-data-sharing-and-the-ahead-of-time-cache)).
- **Late class loading invalidates code.** A subclass or implementor loaded after warm-up (a lazily loaded feature, a plugin, a class generated at run time) breaks the CHA dependencies of every method compiled under the old hierarchy, and those methods are made not entrant at the moment of the load, before the new class is even used [Lab: DeoptimizationTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s02/DeoptimizationTest.java) [Src: HotSpot jdk-25-ga, codeCache.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/code/codeCache.cpp). Evidence: "made not entrant: marked for deoptimization" lines in the compilation log next to the class load.
- **Configuration, observability and deployment.** The inlining limits are start-up flags (`-XX:MaxInlineSize`, `-XX:FreqInlineSize`, `-XX:InlineSmallCode`, `-XX:MaxInlineLevel`) [Doc: java 25 man page, advanced JIT options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-jit-compiler-options-for-java); raising them makes compiled methods larger and fills the code cache faster ([§1](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation)), and the defaults are what the JDK is tuned and tested with. `-XX:CompileCommand=dontinline,<method>` and `inline,<method>` are for experiments that test a hypothesis, not for production. Every deployment starts with an empty profile, so a fleet that runs different traffic mixes per region or tenant can compile the same code differently on different pods.

> [!NOTE]
> **Version notes.** Java 17: compiled code that had been made not entrant was later reclaimed through a "zombie" state, and `PrintCompilation` printed a "made zombie" line for it [Src: HotSpot jdk-17-ga, nmethod.cpp](https://github.com/openjdk/jdk/blob/jdk-17-ga/src/hotspot/share/code/nmethod.cpp); the string is gone from HotSpot 21's `nmethod.cpp` [Src: HotSpot jdk-21-ga, nmethod.cpp](https://github.com/openjdk/jdk/blob/jdk-21-ga/src/hotspot/share/code/nmethod.cpp), so scripts that count zombie lines find none on current releases. Java 25: C2's inlining decisions are collected by a new printer, `printinlining.cpp` (absent from the jdk-24-ga tag), which prints every attempt at one call site on one line, joined by `callee changed to` [Src: HotSpot jdk-25-ga, printinlining.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/opto/printinlining.cpp); parsers written for older `PrintInlining` output need checking. `PrintInlining` is a diagnostic flag in every release covered here, and its format is not a supported interface [Doc: java 25 man page, advanced options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-options-for-java).

### Best practices and anti-patterns

- Do write small, single-purpose methods for clarity, and expect the JIT to inline them, because C2 inlines callees up to 325 bytecode bytes at a frequent call site and the lab's 8-byte callee was inlined by both compilers [Lab: InliningTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s02/InliningTest.java). Do not merge methods by hand "to save calls".
- Do keep very large methods off hot paths, or split out their hot part, because a callee over the size limit is never inlined, and nothing in the caller can be optimized across that call [Lab: InliningTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s02/InliningTest.java) [Src: HotSpot jdk-25-ga, bytecodeInfo.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/opto/bytecodeInfo.cpp).
- Do not add `final` to methods or classes to make calls faster, because C2 already inlines a method with a single loaded implementation through class hierarchy analysis [Lab: DeoptimizationTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s02/DeoptimizationTest.java); use `final` (or a sealed hierarchy) when it expresses the design.
- Do look at the receiver mix at a hot interface call before blaming the interface, because what slows the site is several classes in comparable shares at that one call, not the number of implementations in the codebase [Lab: DevirtualizationTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s02/DevirtualizationTest.java). Where a hot loop really handles a mixed population, grouping the work by type keeps each site monomorphic; measure it with JMH first ([§4](#4-microbenchmarking-with-jmh-and-why-naive-timing-lies)).
- Do use the JDK's methods (`System.arraycopy`, `Arrays.copyOf`, `Arrays.equals`, `String` methods) instead of hand-written loops for the same work, because many of them are intrinsics, or are built on one (`Arrays.copyOf` calls `System.arraycopy` [Src: JDK 25, Arrays.java](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/Arrays.java)), that C2 replaces with hand-written machine code [Src: HotSpot jdk-25-ga, vmIntrinsics.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/classfile/vmIntrinsics.hpp) [Lab: InliningTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s02/InliningTest.java).
- Do not use exceptions or rare branches as a normal control path in hot code, because a path the profile has never seen is compiled as an uncommon trap, and the first time it runs it costs a deoptimization and a recompilation [Lab: DeoptimizationTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s02/DeoptimizationTest.java).
- Do keep the JFR `jdk.Deoptimization` event in your continuous recording (it is on in the default settings) rather than enabling diagnostic flags in production, because it carries the method, reason and action at low cost and needs no unsupported options [Src: JDK 25, default.jfc](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.jfr/share/conf/jfr/default.jfc) [Doc: java 25 man page, advanced options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-options-for-java).
- Do not raise `-XX:MaxInlineSize`, `-XX:FreqInlineSize` or `-XX:MaxInlineLevel` from a blog post, because larger inlining means larger compiled methods and a fuller code cache ([§1](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation)), and only a benchmark of your own hot path can show a gain.

Inlining and deoptimization have no security dimension of their own: the JIT cannot change a program's results, and the diagnostic flags are start-up options; access to the tools that read a running JVM is covered in [§5](#5-the-diagnostic-command-line-tools-jcmd-jstack-jmap-jstat-and-jinfo).

### Misconceptions and traps

- *"Virtual calls are slow."* A virtual or interface call that sees one or two receiver classes is compiled as a class check plus inlined code, which is as good as a static call [Lab: DevirtualizationTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s02/DevirtualizationTest.java); only a call site that really sees many classes stays a table dispatch. The myth comes from C++ textbooks, where a virtual call is always an indirect call through a table, and from early JVMs without profile-guided inlining.
- *"Mark methods `final` to make them faster."* Class hierarchy analysis already treats a method with one loaded implementation as if it were final, and inlines it [Lab: DeoptimizationTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s02/DeoptimizationTest.java) [Src: HotSpot jdk-25-ga, dependencies.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/code/dependencies.hpp); `final` only spares the JVM a dependency that, in a stable application, is never broken. The myth survives because `final` really does matter in languages compiled ahead of time, and because a `final` field can be a real constant for the compiler, which is a different thing.
- *"Once a method is compiled, it stays compiled."* Compiled code is thrown away when a speculation fails (an uncommon trap) or a class load breaks a dependency, and the method then runs in the interpreter until it is compiled again [Lab: DeoptimizationTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s02/DeoptimizationTest.java). It comes from thinking of the JIT as a one-time compiler; the `made not entrant` lines in every compilation log say otherwise.
- *"The JIT can optimize away anything a benchmark does."* C2 removes work whose result is unused or constant and paths the profile says never run; it cannot remove work whose result is observed. Benchmarks lie when they let the result go unused or feed constant input, which is what JMH's `Blackhole` and state objects prevent ([§4](#4-microbenchmarking-with-jmh-and-why-naive-timing-lies)). The opposite mistake is as common: a benchmark of a call site with one receiver class measures inlined code, while production, with three classes at that site, runs a virtual call [Lab: DevirtualizationTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s02/DevirtualizationTest.java).
- *"Small methods cost a call each."* C2 inlines callees up to `MaxInlineSize` (35 bytes) at call sites that have run, and up to `FreqInlineSize` at frequent ones [Doc: java 25 man page, advanced JIT options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-jit-compiler-options-for-java) [Src: HotSpot jdk-25-ga, bytecodeInfo.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/opto/bytecodeInfo.cpp), so getters and small helpers disappear in hot code [Lab: InliningTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s02/InliningTest.java). The myth is the reason some code is written as one long method, which is exactly what defeats inlining.

Questions that drill this section: [Q10.02](#q10-02), [Q10.03](#q10-03), [Q10.04](#q10-04).

## 3. Warm-up and start-up: class data sharing and the ahead-of-time cache
### The problem it solves

An order service runs on pods with one CPU each. A new pod takes many seconds before its readiness probe passes, and when it starts taking traffic its p99 latency is several times that of a pod that has been up for an hour. Two different costs are stacked here. **Start-up** is the work before the application can answer at all: finding, reading, parsing, verifying and linking thousands of classes, running their static initializers, and the framework's own scanning and wiring. **Warm-up** is the work after that, until the code runs at full speed: the interpreter profiles, then C1 and C2 compile, as [§1](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation) and [§2](#2-what-the-jit-does-inlining-devirtualization-intrinsics-and-deoptimization) describe. Both are paid again by every JVM, although most applications start the same way every time; JEP 483 builds on exactly that observation: "applications tend to repeat themselves, often doing essentially the same thing every time they start" [Doc: JEP 483](https://openjdk.org/jeps/483).

HotSpot can move part of both costs out of the start: **class data sharing (CDS)** keeps classes in an already-parsed form in an archive file, and the **ahead-of-time (AOT) cache** [Final since Java 24, JEP 483] of Java 24 and 25 keeps them loaded and linked, together with method profiles from a training run [Final since Java 25, JEP 515] [Doc: JEP 483](https://openjdk.org/jeps/483) [Doc: JEP 515](https://openjdk.org/jeps/515). In the lab, a small program that uses streams, lambdas and a record logged 895 class loads with sharing turned off, none of them from an archive; with the JDK's default CDS archive, 843 of its 882 class loads came from the archive; with an AOT cache made by one training run, all 945 did, the application's own classes and lambdas included [Lab: CdsArchiveTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s03/CdsArchiveTest.java) [Lab: AotCacheTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s03/AotCacheTest.java). The whole run took a median of 101 ms, 62 ms and 34 ms in the three modes (wall time of the child JVM, 7 runs each, 2026-12-11, 4 CPUs; the tests assert where classes come from, never a time).

### Mental model

Back to the warehouse of [§1](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation), which is rebuilt from scratch every morning. Before the first box can move, someone unpacks the procedure binders, translates them into the house format and files them on the shelves: that is start-up. Then the day's tallies slowly show which procedures matter, and the expert builds machines for them: that is warm-up. **CDS** is a delivery of binders already translated into the house format, so they only need to be put on the shelf. The **AOT cache** is a delivery of the shelving unit fully assembled, with yesterday's tally sheets in the drawer, so the expert can start building machines in the first hour. The deliveries are made for one warehouse: if the layout changed (another JDK, another class path, another heap configuration), the warehouse refuses them and unpacks from scratch.

In HotSpot terms, an archive file holds class metadata in the form the JVM uses in memory, and the JVM maps the file instead of parsing class files. A **training run** is a run of the application whose only purpose is to record what it loads and what it executes; the cache made from it is valid only for runs that are "essentially similar" [Doc: JEP 483](https://openjdk.org/jeps/483).

```mermaid
flowchart LR
    subgraph Cold["cold start, every JVM"]
        direction LR
        R["read and parse class files"] --> L["load and link"] --> P["interpret and profile"] --> J["JIT-compile hot methods"]
    end
    subgraph AOT["with an AOT cache (Java 25)"]
        direction LR
        T["training run (record)"] --> C["AOT configuration"] --> A["assembly (create)"] --> F[("app.aot: classes loaded and linked, method profiles")]
        F --> Prod["each production run: classes available at once, JIT starts from the stored profiles"]
    end
```

What to notice: the cache moves the parsing, loading, linking and first profiling from every start to one training run, and it says nothing about compiled code: the production run still compiles every hot method itself, only sooner.

### How it actually works

Nothing here changes what a program does. The JLS and JVMS leave the JVM free to decide when classes are loaded and linked, which is why JEP 483 can say the application "observes classes being loaded and linked as if the JVM did that work at the exact moment requested — though unaccountably fast" [Doc: JEP 483](https://openjdk.org/jeps/483); class loading, linking and initialization themselves are [08 §4](08-jvm-memory-and-class-loading.md#4-class-loading-linking-and-initialization), and the first-call cost of each lambda call site is [05 §2](05-java-lambdas-streams-optional.md#2-how-lambdas-compile-and-capture-invokedynamic-and-effectively-final). Every archive, flag and message below is HotSpot's.

**What start-up spends its time on.** JEP 483 lists it: scanning JAR files and reading and parsing class files; loading the parsed data into class objects and linking them, "which involves verifying bytecodes and resolving symbolic references, which in turn may involve instantiating lambda objects"; running static initializers; and, in a framework application, the framework's own discovery of annotated components [Doc: JEP 483](https://openjdk.org/jeps/483). CDS removes the reading and parsing; the AOT cache also removes the loading and linking. Static initializers still run in the production JVM, and so does the framework's wiring.

**Class data sharing and the default archive.** A CDS archive holds class metadata after parsing, in a format the JVM maps into memory; its read-only part can be shared by several JVMs on one machine [Doc: java 25 man page, Application Class Data Sharing](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#application-class-data-sharing). Since Java 12 the JDK build creates a default archive [Doc: JEP 341](https://openjdk.org/jeps/341), `lib/server/classes.jsa`, which "contains about 1300 core library classes that are used by most applications", and the JVM uses it unless `-Xshare:off` is given [Doc: java 25 man page, Using CDS archives](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#using-cds-archives). `-Xshare:auto`, the default, uses shared data "if possible"; `-Xshare:on` fails when it cannot and "should not be used in production environments" [Doc: java 25 man page, extra options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#extra-options-for-java). `-Xlog:class+load` says where each class came from: `shared objects file` for a static archive, `shared objects file (top)` for a dynamic one, a `file:` URL for a class path entry, `jrt:/<module>` for the JDK's run-time image [Src: HotSpot jdk-25-ga, instanceKlass.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/oops/instanceKlass.cpp). In the lab, `java.lang.Object` came from `shared objects file` by default and from `jrt:/java.base` with `-Xshare:off`, while the application class came from its JAR in both runs [Lab: CdsArchiveTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s03/CdsArchiveTest.java).

**Application classes: AppCDS and dynamic archives.** JEP 310 (Java 10) let the built-in platform and application class loaders, and custom loaders, use archived classes, so application classes could be archived too [Doc: JEP 310](https://openjdk.org/jeps/310). The man page describes three ways to make such an archive, each based on a trial run of the application: `-Xshare:dump` with a class list recorded by `-XX:DumpLoadedClassList` (a *static* archive that replaces the default one), `-XX:ArchiveClassesAtExit=<file>` (a *dynamic* archive written when the JVM exits), and `jcmd <pid> VM.cds static_dump|dynamic_dump` against a running JVM; `-XX:+AutoCreateSharedArchive` with `-XX:SharedArchiveFile` creates a dynamic archive on the first run and uses it on the next ones [Doc: java 25 man page, Manually Creating CDS Archives](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#manually-creating-cds-archives). A dynamic archive (JEP 350, Java 13) is a layer on top of the default archive: it holds only the classes the base archive does not, and it records CRC values of the base layer, so it is disabled when the base archive differs [Doc: JEP 350](https://openjdk.org/jeps/350). In the lab, after a run with `-XX:ArchiveClassesAtExit=app.jsa`, the next run with `-XX:SharedArchiveFile=app.jsa` loaded the application class and its nested record from `shared objects file (top)` and `java.lang.Object` from the base archive [Lab: CdsArchiveTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s03/CdsArchiveTest.java). The man page now steers new users elsewhere: the dynamic archive "supports fewer optimizations than available for the static CDS archive. If the full set of CDS/AOT optimizations are desired, consider using the AOT cache" [Doc: java 25 man page, Using CDS archives](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#using-cds-archives).

**The AOT cache: training, assembly, production.** JEP 483 (Java 24) extends CDS so that the cache stores classes "after reading, parsing, loading, and linking them" [Doc: JEP 483](https://openjdk.org/jeps/483). The man page names the three phases: *training*, which runs the application "with a representative work-load" and saves what it observed in an AOT configuration file; *assembly*, which turns the configuration into the cache; and *production*, which runs with the cache [Doc: java 25 man page, Ahead-of-Time Cache](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#ahead-of-time-cache). In Java 24 that took two commands, `-XX:AOTMode=record -XX:AOTConfiguration=app.aotconf` and then `-XX:AOTMode=create -XX:AOTConfiguration=app.aotconf -XX:AOTCache=app.aot`, and the second "doesn't run the application, it just creates the cache" [Doc: JEP 483](https://openjdk.org/jeps/483). Java 25 adds the one-step form, `-XX:AOTCacheOutput=app.aot`, which splits one invocation into a training run and a cache creation in a second JVM, with a temporary configuration file it deletes afterwards [Doc: JEP 514](https://openjdk.org/jeps/514). The lab ran both forms: the two-step `create` printed nothing from the application, and in both cases the production run loaded the application's classes from `shared objects file` [Lab: AotCacheTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s03/AotCacheTest.java).

What makes the cache more than an archive is *linking* ahead of time. When `-XX:AOTMode` is used (and the one-step form uses it internally), `-XX:+AOTClassLinking` is enabled automatically and allows "more advanced optimizations (such as ahead-of-time resolution of invokedynamic instructions)" [Doc: java 25 man page, Ahead-of-Time Cache](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#ahead-of-time-cache). The lab shows the effect on lambdas: without a cache, each lambda class of the application was spun at run time (its source is the defining class), while with the cache every one of them came from `shared objects file`, and no class at all was read from a JAR or generated [Lab: AotCacheTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s03/AotCacheTest.java). JEP 483's own measurements, on JDK 23 and 24, give the size of the effect on real programs: Spring PetClinic 3.2.0, which loads about 21,000 classes, started in 4.486 s without a cache and 2.604 s with one, and of that gain most came from the parsing CDS already did, while for a small stream program most came from loading and linking [Doc: JEP 483](https://openjdk.org/jeps/483).

**Method profiles in the cache (Java 25).** JEP 515 stores in the cache the method profiles the training run collected, so that "the JIT compiler [can] generate native code immediately upon application startup, rather than having to wait for profiles to be collected"; profiling continues in production, "since an application's behavior in production can diverge from what was observed in training" [Doc: JEP 515](https://openjdk.org/jeps/515). It needs no new option: the same training run records them. In HotSpot 25's compilation policy, a method that reached tier 4 in training and has a stored profile skips tier 3, the fully profiling C1 tier, and goes to tier 2 (C1 with limited profiling) while it waits to be compiled at tier 4 [Src: HotSpot jdk-25-ga, compilationPolicy.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compilationPolicy.cpp). The lab shows exactly that: a hot `checksum` method was compiled first at tier 3 in a cold JVM and first at tier 2, never at tier 3, with a cache trained on a longer run of the same program; the diagnostic flag `AOTReplayTraining` was set to `true` ergonomically with the cache and `false` without it [Lab: AotProfileTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s03/AotProfileTest.java). The Java 25 man page has not caught up: it still says the cache "currently contains Java classes and heap objects" and that profiles may come "in future JDK releases" [Doc: java 25 man page, Ahead-of-Time Cache](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#ahead-of-time-cache); JEP 515 is delivered in 25, and the lab is the evidence. No compiled code is stored in 25 (later releases: [§1](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation) Version notes).

**When the cache is refused.** The training run and every later run "must be essentially similar" [Doc: JEP 483](https://openjdk.org/jeps/483):

| Rule (JEP 483, man page) | What the lab showed |
|---|---|
| Same JDK release, same OS and CPU architecture | not tested (one JDK per lab) |
| Class path identical to the training one, or the training one with entries appended at the end | an extra JAR in front: `shared class paths mismatch`; an extra JAR at the end: cache used (one manual run, 2026-12-11) |
| Class path entries are JAR files only, not directories | a training run on a class directory ended with "non-empty directory" and no cache file |
| A JAR "modified after the archive is generated" cannot be used | a JAR whose timestamp moved one minute: "timestamp has changed" |
| Same module options; no `--add-opens`, `--add-exports`, `--patch-module` and similar; no JVMTI agents that rewrite classes | not tested |
| A different garbage collector is allowed | a cache trained under G1 served every class under Serial, Parallel and Shenandoah (one manual run each, 2026-12-11) |

Rows: [Doc: JEP 483](https://openjdk.org/jeps/483) [Doc: java 25 man page, restrictions on class path and module path](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#restrictions-on-class-path-and-module-path) [Lab: AotCacheTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s03/AotCacheTest.java). One condition hides behind the collector exception: the compressed-pointer mode of [08 §2](08-jvm-memory-and-class-loading.md#2-object-layout-headers-compressed-pointers-and-compact-object-headers) must be the same. A run with `-Xmx32g`, which turns compressed oops off, refused a cache trained with the default heap ("The saved state of UseCompressedOops and UseCompressedClassPointers is different from runtime") [Lab: AotCacheTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s03/AotCacheTest.java), and so did a ZGC run with that same cache, while a cache trained under ZGC was used under ZGC (one manual run each, 2026-12-11; JEP 483 still lists ZGC as unsupported, which was true of Java 24).

What the JVM does on a refusal depends on `-XX:AOTMode`. The default, `auto`, prints the reason and continues without the cache, which the man page calls "the recommended mode for production environments"; `-XX:AOTMode=on` prints an error and exits, "a 'fail-fast' debugging aid" [Doc: java 25 man page, Ahead-of-Time Cache](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#ahead-of-time-cache). The lab adds one detail the documents do not spell out: after a refused cache, the run loaded no class at all from an archive, not even `java.lang.Object`, because the AOT cache takes the place of the default CDS archive (with `-XX:AOTCache` the JVM loads that file "as the AOT cache", and only without it "a default CDS archive from the JDK installation directory" [Doc: java 25 man page, Ahead-of-Time Cache](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#ahead-of-time-cache)); a broken cache leaves the JVM slower than no cache option at all [Lab: AotCacheTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s03/AotCacheTest.java). `-Xlog:aot` explains a refusal step by step, and the man page recommends `-XX:AOTMode=auto -Xlog:aot` to check a command line [Doc: java 25 man page, Ahead-of-Time Cache](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#ahead-of-time-cache).

**What a training run must do.** The cache helps only "insofar as the training run does similar things as production runs": JEP 483 recommends a run that configures the application fully and exercises "typical production code paths", for example a separate training main class or a set of short smoke tests, and warns against large test suites, which put classes in the cache that production never loads [Doc: JEP 483](https://openjdk.org/jeps/483). Profiles follow the same rule: only methods that ran hot in training have one ([§2](#2-what-the-jit-does-inlining-devirtualization-intrinsics-and-deoptimization) explains why a profile of the wrong traffic is worse than a late one). The one-step form has a memory cost: the assembly JVM "uses its own Java heap with the same size as the heap used for the training run", so the environment needs twice the heap; JEP 514 recommends the two-step form when that does not fit, or when training should run on a small instance and assembly on a large one [Doc: JEP 514](https://openjdk.org/jeps/514).

**GraalVM Native Image** is a different product, not a JVM option: its builder analyzes the application under a "closed-world assumption" ("no new elements can be added at run time, for example, through class loading") and compiles it into a native executable that "starts in milliseconds" with "no warmup" [Doc: GraalVM Native Image, NativeImageBasics.md](https://github.com/oracle/graal/blob/master/docs/reference-manual/native-image/NativeImageBasics.md) [Doc: GraalVM Native Image, README.md](https://github.com/oracle/graal/blob/master/docs/reference-manual/native-image/README.md). Packaging a Spring Boot application that way is [21](21-spring-boot-actuator-and-operations.md)'s subject.

### Code

The approach: let the JVM report where every class came from. Each lab run writes `-Xlog:class+load` to its own file, a small parser classifies the `source:` of each line, and the tests assert the origin of named classes and the absence of whole origins, never a start-up time. The surefire class path is made of directories, which the AOT cache rejects, so the tests pack the probe into a JAR and start `java` themselves.

1. Write the probe's classes into `app.jar` (`AppJar`), and start every JVM in a temporary directory with the container's `*_OPTIONS` variables removed (`JavaProcess`).
2. Make the archive or cache with the documented commands: `-XX:ArchiveClassesAtExit`, `-XX:AOTCacheOutput` [Final since Java 25, JEP 514] [Doc: JEP 514](https://openjdk.org/jeps/514), or `AOTMode=record` then `create`.
3. Run the probe again with the archive or cache and `-Xlog:class+load:file=…`, plus a cold run for comparison.
4. Assert the origins; for refusals, assert the JVM's message and that the classes came from the JAR.

The parser's whole decision is the `source:` text, in the format HotSpot prints it [Src: HotSpot jdk-25-ga, instanceKlass.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/oops/instanceKlass.cpp):

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m10/s03/ClassLoadLine.java
    public Origin origin() {
        return switch (source) {
            case TOP_LAYER -> Origin.ARCHIVE_TOP_LAYER;
            case ARCHIVE -> Origin.ARCHIVE;
            default -> fileOrigin(source);
        };
    }

    private static Origin fileOrigin(String source) {
        if (source.startsWith("jrt:/")) {
            return Origin.JDK_IMAGE;
        }
        if (source.startsWith("file:")) {
            return source.endsWith("/") ? Origin.DIRECTORY : Origin.JAR_FILE;
        }
        return Origin.GENERATED;
    }
```

The one-step cache, compared with a cold run of the same JAR:

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m10/s03/AotCacheTest.java
    void oneStepCache_servesApplicationClasses() throws Exception {
        JavaProcess.Result training = train();
        JavaProcess.Result cold = JavaProcess.runLoggingClassLoads(dir, List.of("-cp", "app.jar", APP));
        JavaProcess.Result cached = JavaProcess.runLoggingClassLoads(dir, PRODUCTION);

        assertThat(training.output()).anySatisfy(line -> assertThat(line).startsWith("AOTCache creation is complete"));
        assertThat(originOf(cached, APP)).isEqualTo(Origin.ARCHIVE);
        assertThat(originOf(cached, APP + "$Order")).isEqualTo(Origin.ARCHIVE);
        assertThat(ClassLoadLine.parseAll(cached.classLoads()))
                .filteredOn(line -> line.className().startsWith(APP + "$$Lambda"))
                .isNotEmpty()
                .allSatisfy(lambda -> assertThat(lambda.origin()).isEqualTo(Origin.ARCHIVE));
        assertThat(ClassLoadLine.countByOrigin(cold.classLoads())).containsKeys(Origin.JAR_FILE, Origin.GENERATED);
        assertThat(ClassLoadLine.countByOrigin(cached.classLoads()))
                .doesNotContainKeys(Origin.JAR_FILE, Origin.GENERATED);
        assertThat(cached.output()).isEqualTo(cold.output());
    }
```

What the training run printed, and three class-load lines from a cold run and from a cached run (one manual run of the same program, 2026-12-11; package shortened, paths cut). The `Picked up JAVA_TOOL_OPTIONS` line comes from the assembly JVM, to which the launcher passes its options through that variable:

```text
Temporary AOTConfiguration recorded: app.aot.config
Launching child process /opt/jdk-25/bin/java to assemble AOT cache app.aot using configuration app.aot.config
Picked up JAVA_TOOL_OPTIONS: -Djava.class.path=app.jar -XX:AOTCacheOutput=app.aot -XX:AOTConfiguration=app.aot.config -XX:AOTMode=create
Reading AOTConfiguration app.aot.config and writing AOTCache app.aot
AOTCache creation is complete: app.aot 10711040 bytes
Removed temporary AOT configuration file app.aot.config

cold:   [0.026s][info][class,load] app.StartupApp source: file:/…/app.jar
cold:   [0.027s][info][class,load] java.util.stream.IntPipeline source: jrt:/java.base
cold:   [0.035s][info][class,load] app.StartupApp$$Lambda/0x0000000099040428 source: app.StartupApp
cached: [0.013s][info][class,load] java.util.stream.IntPipeline source: shared objects file
cached: [0.029s][info][class,load] app.StartupApp source: shared objects file
cached: [0.029s][info][class,load] app.StartupApp$$Lambda/0x800000023 source: shared objects file
```

A refusal is a few lines on standard output, at warning and error level, and then the program runs normally:

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m10/s03/AotCacheTest.java
    void classPathMismatch_runsWithoutAnyArchive() throws Exception {
        train();
        Files.copy(dir.resolve("app.jar"), dir.resolve("other.jar"));

        JavaProcess.Result run =
                JavaProcess.runLoggingClassLoads(dir, List.of("-XX:AOTCache=app.aot", "-cp", "other.jar:app.jar", APP));

        assertThat(run.text()).contains("shared class paths mismatch");
        assertThat(originOf(run, APP)).isEqualTo(Origin.JAR_FILE);
        assertThat(ClassLoadLine.countByOrigin(run.classLoads())).doesNotContainKey(Origin.ARCHIVE);
    }
```

```text
[0.014s][warning][aot] The name of app classpath [1] does not match: expected 'app.jar', got 'other.jar'
[0.014s][error  ][aot] An error has occurred while processing the AOT cache. Run with -Xlog:aot for details.
[0.014s][error  ][aot] shared class paths mismatch (hint: enable -Xlog:class+path=info to diagnose the failure)
[0.014s][error  ][aot] Unable to map shared spaces
```

The profile effect, read from `-XX:+PrintCompilation` with the parser of [§1](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation) (`standardTiers` keeps the non-OSR compilations that installed code for `WarmupApp::checksum`):

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m10/s03/AotProfileTest.java
    void cachedProfile_skipsTier3() throws Exception {
        List<Integer> cold = standardTiers(List.of());
        List<Integer> cached = standardTiers(List.of("-XX:AOTCache=app.aot"));

        assertThat(cold).first().isEqualTo(3);
        assertThat(cached).first().isEqualTo(2);
        assertThat(cached).doesNotContain(3);
    }
```

```text
cold:   29   49       3       app.WarmupApp::checksum (35 bytes)
cold:   31   68       4       app.WarmupApp::checksum (35 bytes)
cached: 27   72       2       app.WarmupApp::checksum (35 bytes)
cached: 30   88       4       app.WarmupApp::checksum (35 bytes)
```

(One manual run each, 2026-12-11, package shortened; in 3 of 5 cached runs the short program ended before the tier-4 compilation, which is why the test asserts only the first tier and the absence of tier 3.)

On a real service the commands are the documented ones (the `java` man page and JEPs 483 and 514); the training command should run a representative workload and then exit:

```bash
# One step (Java 25): training run, then the cache is assembled in a second JVM
java -XX:AOTCacheOutput=app.aot -cp app.jar com.example.App
# Two steps: train on a small instance, assemble where memory is plentiful
java -XX:AOTMode=record -XX:AOTConfiguration=app.aotconf -cp app.jar com.example.App
java -XX:AOTMode=create -XX:AOTConfiguration=app.aotconf -XX:AOTCache=app.aot -cp app.jar
# Production, with the reasons for any refusal in the log
java -XX:AOTCache=app.aot -Xlog:aot -cp app.jar com.example.App
# CI check of the exact production command line: exits if the cache cannot be used
java -XX:AOTCache=app.aot -XX:AOTMode=on -cp app.jar com.example.App
```

### Failure modes and operations

- **The cache is refused and nobody notices.** With the default `AOTMode=auto` a refused cache costs only a few log lines, and the service starts, slower than before: in the lab the refused run loaded nothing from any archive, the default CDS archive included [Lab: AotCacheTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s03/AotCacheTest.java). The usual causes are the rules of the table above: a class path assembled in a different order (a launcher script that lists a directory of JARs, for example), a JAR rebuilt or touched after training (the check is on the file, so identical contents with a new timestamp are enough), a different JDK update in the runtime image than in the build stage, or an option added by the platform (a JVMTI agent that rewrites classes, `--add-opens`) [Doc: JEP 483](https://openjdk.org/jeps/483). Evidence: `[aot]` lines at `error` level in the service's standard output, the `-Xlog:aot` detail, and the absence of `shared objects file` in a `-Xlog:class+load` sample. Prevention: a CI step that starts the exact production command line with `-XX:AOTMode=on`, which exits when the cache cannot be used [Lab: AotCacheTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s03/AotCacheTest.java).
- **A heap or collector change between training and production.** Compressed pointers must be in the same mode in both runs, so a production heap of 32 GB or more, or ZGC in production with a cache trained under G1, makes the cache unusable [Lab: AotCacheTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s03/AotCacheTest.java). The trap is training with a small default heap on a build machine and running with a large `-Xmx` in production. Train with the production JVM options.
- **A training run that exercises nothing.** A training run that only starts the application and exits caches the start-up classes but no request-handling classes and no request-path profiles, so the first requests still pay for loading and profiling them; JEP 483's advice is a run that "fully configure[s] itself and exercise[s] typical production code paths" [Doc: JEP 483](https://openjdk.org/jeps/483). The opposite mistake, a training run driven by a full test suite, fills the cache with classes production never loads.
- **The one-step command runs out of memory in CI.** The assembly JVM uses a heap of the same size as the training run's, so `-XX:AOTCacheOutput` with `-Xmx4g` needs room for two 4 GB heaps; the two-step workflow avoids it [Doc: JEP 514](https://openjdk.org/jeps/514).
- **Start-up and warm-up compete for the same CPUs.** Class loading, static initialization, the framework's wiring and the JIT compiler threads all run in the first seconds; on a one-CPU container they queue behind each other, so both phases stretch ([§1](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation) covers compiler threads). JEP 515 notes that JIT work "is inherently parallel, so the wall-clock time for warmup can be short when enough hardware resources" are available [Doc: JEP 515](https://openjdk.org/jeps/515). The cache removes loading, linking and the first profiling; it does not remove compilation, and a CPU limit sized for the steady state is often too small for the first minute.
- **Configuration, observability and deployment.** The cache belongs to one JDK release, one OS and CPU architecture and one application [Doc: java 25 man page, Ahead-of-Time Cache](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#ahead-of-time-cache), so it is a build artifact: created in the image build with the same JDK and the same command line as production, and recreated on every JDK update and every application release. It is a large file (10.7 MB for the lab's small program; JEP 483 reports 130 MB for PetClinic [Doc: JEP 483](https://openjdk.org/jeps/483)), which counts against image size. Start-up time is best observed per pod age next to latency ([44](44-observability-logging-metrics-slos.md) owns the dashboards), and readiness and startup probes belong to [49](49-containers-kubernetes-and-aws.md).

> [!IMPORTANT]
> **Production scenario: every deploy makes the autoscaler panic.** *As the interviewer frames it:* "After each deploy of a checkout service, p99 latency is several times its usual value for about a minute and CPU on the new pods is pinned. The autoscaler reacts by adding pods, which are slow too, and the spike lasts longer than the deploy. The pods are healthy and the readiness probe passes. What is happening, and what do you change?"
> **Reasoning.** Slowness that depends on pod age, on code that is fast an hour later, points at warm-up rather than at the code or a dependency: the new JVMs run the request path in the interpreter and at tier 3 while the compiler threads compete with request threads for the same CPUs ([§1](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation)), and each pod also loads and links the request-path classes on its first requests. Confirm it before fixing it: plot p99 and CPU by pod age (pods older than a few minutes should be normal); run `jcmd <pid> Compiler.queue` on a new pod during the spike, where a long queue means the JIT is behind ([§1](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation)); a JFR recording of the first minute has `jdk.Compilation` events (in the default settings only compilations over 1,000 ms are recorded [Src: JDK 25, default.jfc](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.jfr/share/conf/jfr/default.jfc)). Rule out the other age-dependent causes with the same breakdown: connection pools and caches that fill lazily, and a heap that is still growing ([09 §8](09-jvm-garbage-collection.md#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)). The autoscaler makes it worse because it scales on CPU, and a warming pod is CPU-bound by design. Fixes, cheapest first: let a pod become ready only after a short burst of realistic warm-up requests, and ramp the traffic a new pod receives ([49](49-containers-kubernetes-and-aws.md) owns readiness probes and traffic shifting); ship an AOT cache trained on a realistic workload, which removes class loading and linking and lets hot methods skip the profiling tier ([Lab: AotProfileTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s03/AotProfileTest.java)); give pods more CPU than the steady state needs, at least for start-up; ignore the first minutes of a pod's CPU in the autoscaling signal. Prevention: track p99 by pod age as a release metric, and check in CI that the production command line can use the cache (`-XX:AOTMode=on`).

> [!NOTE]
> **Framework vs language.** The archives, the AOT cache, the training run and every flag and message here are HotSpot's; the JLS and JVMS only allow the JVM to load and link classes earlier than a program asks for them, which is why a cache cannot change results [Doc: JEP 483](https://openjdk.org/jeps/483). Spring Boot 4.1 documents a workflow on top: extract the executable JAR with `java -Djarmode=tools -jar my-app.jar extract`, run the extracted application once with `-XX:AOTCacheOutput=app.aot -Dspring.context.exit=onRefresh`, then start it with `-XX:AOTCache=app.aot`; it recommends the AOT cache on Java 25 and CDS (`-XX:ArchiveClassesAtExit`) before, and says the cache must be used "with the extracted form of the application, otherwise it has no effect" [Doc: Spring Boot 4.1.2 reference, AOT Cache (source)](https://github.com/spring-projects/spring-boot/blob/v4.1.2/documentation/spring-boot-docs/src/docs/antora/modules/reference/pages/packaging/aot-cache.adoc). That property is Spring Framework's: when the context finishes refreshing, the lifecycle processor calls `Runtime.getRuntime().halt(0)` [Src: Spring Framework v7.0.10, DefaultLifecycleProcessor.java](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/context/support/DefaultLifecycleProcessor.java), so such a training run records start-up, not requests. Boot's AOT processing, buildpacks and native images are [21](21-spring-boot-actuator-and-operations.md).

> [!NOTE]
> **Version notes.** Java 8 and 9: CDS exists for the JDK's own classes only ("Currently CDS only allows the bootstrap class loader to load archived classes") [Doc: JEP 310](https://openjdk.org/jeps/310); before Java 12, outside the Windows installer, users had to run `java -Xshare:dump` themselves to get an archive [Doc: JEP 341](https://openjdk.org/jeps/341). Java 10: application class-data sharing [Final since Java 10, JEP 310], then enabled with `-XX:+UseAppCDS` [Doc: JEP 310](https://openjdk.org/jeps/310), a flag Java 25 rejects as unrecognized (observed 2026-12-11). Java 11: `-Xshare:auto` became the default for the server VM [Doc: JEP 341](https://openjdk.org/jeps/341). Java 12: a default CDS archive ships with the JDK [Final since Java 12, JEP 341]. Java 13: dynamic archives with `-XX:ArchiveClassesAtExit` [Final since Java 13, JEP 350]. Java 24 (not an LTS release): the AOT cache with class loading and linking [Final since Java 24, JEP 483]. Java 25 (default): one-step cache creation with `-XX:AOTCacheOutput` [Final since Java 25, JEP 514] and method profiles in the cache [Final since Java 25, JEP 515]. Java 27 (not an LTS release): `-XX:AOTMode=on` is renamed `-XX:AOTMode=required` (update note on JEP 483) [Doc: JEP 483](https://openjdk.org/jeps/483). Java 28 (not an LTS release): compiled code in the cache, JEP 544 ([§1](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation)).

### Best practices and anti-patterns

- Do measure start-up and warm-up separately (time to ready, and p99 by pod age after ready), because they have different causes and different fixes: class loading and initialization for the first, profiling and compilation for the second [Doc: JEP 483](https://openjdk.org/jeps/483) [Doc: JEP 515](https://openjdk.org/jeps/515).
- Do keep the default CDS archive on: never ship `-Xshare:off`, because in the lab it turned 843 archived class loads into 0 and the same program took about 60% longer [Lab: CdsArchiveTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s03/CdsArchiveTest.java); and do not ship `-Xshare:on`, which the man page reserves for testing [Doc: java 25 man page, extra options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#extra-options-for-java).
- Do build the AOT cache in the same pipeline step that builds the image, with the same JDK, class path (JAR files only) and JVM options as production, because any difference makes the JVM refuse it [Doc: JEP 483](https://openjdk.org/jeps/483) [Lab: AotCacheTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s03/AotCacheTest.java). Do not copy a cache between JDK updates or application releases.
- Do drive the training run with a realistic, short workload (a training main or smoke tests that call the main request paths), because the cache and its profiles only cover what training ran, and a large test suite fills it with classes production never loads [Doc: JEP 483](https://openjdk.org/jeps/483) [Doc: JEP 515](https://openjdk.org/jeps/515).
- Do run production with the default `AOTMode` and check compatibility in CI with `-XX:AOTMode=on`, because `auto` keeps a service starting when the cache is refused while `on` turns the refusal into a failed build step [Doc: java 25 man page, Ahead-of-Time Cache](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#ahead-of-time-cache) [Lab: AotCacheTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s03/AotCacheTest.java).
- Do alert on `[aot]` error lines in start-up logs, because a refused cache also loses the default CDS archive and the service then starts slower than with no cache at all [Lab: AotCacheTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s03/AotCacheTest.java).
- Do not fix warm-up with `-XX:TieredStopAtLevel=1` or by making the service "ready" before it has seen traffic, because the first gives up C2 for the life of the JVM ([§1](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation)) and the second moves the cost onto real users; warm up with realistic requests before readiness, and keep the profile honest ([§2](#2-what-the-jit-does-inlining-devirtualization-intrinsics-and-deoptimization)).
- **Security:** Do store archive and cache files where only the deployment can write them, read-only in the image, because the JVM maps their contents as class metadata; the man page says that "to guarantee the security and proper operation of CDS, the user must ensure that the CDS archive files used by Java applications cannot be modified without proper authorization", and offers `-XX:+VerifySharedSpaces` only as a CRC check for accidental damage [Doc: java 25 man page, advanced runtime options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-runtime-options-for-java).

### Misconceptions and traps

- *"CDS is only for the JDK's own classes."* Once true: until Java 10, only the bootstrap class loader could use archived classes [Doc: JEP 310](https://openjdk.org/jeps/310). Now: application classes can be archived with a static or dynamic archive, and the AOT cache holds them loaded and linked; in the lab the application class and its lambdas came from the cache [Lab: AotCacheTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s03/AotCacheTest.java) [Changed in Java 10: AppCDS, JEP 310]. The myth survives because the only archive most people ever use, without knowing it, is the JDK's default one.
- *"The AOT cache compiles Java to native code."* In Java 25 it stores classes already loaded and linked, and method profiles; the JIT still compiles every hot method in each production JVM, only earlier [Doc: JEP 483](https://openjdk.org/jeps/483) [Doc: JEP 515](https://openjdk.org/jeps/515) [Lab: AotProfileTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s03/AotProfileTest.java). Storing compiled code is for later releases (this section's Version notes). The name invites the confusion, and so did `jaotc`, the experimental ahead-of-time compiler of Java 9 to 16 ([§1](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation)).
- *"Start-up and warm-up are the same problem."* Start-up ends when the application can answer; warm-up ends when it answers at full speed. CDS and the class part of the AOT cache shorten the first; the profiles in the cache, warm-up traffic and CPU headroom shorten the second [Doc: JEP 483](https://openjdk.org/jeps/483) [Doc: JEP 515](https://openjdk.org/jeps/515). The two are confused because both show up as "the new pod is slow", and a readiness probe that passes early hides start-up cost inside warm-up.
- *"A native image is always faster."* A GraalVM native image starts in milliseconds with no warm-up, but it is built under a closed-world assumption, so nothing can be added at run time through class loading [Doc: GraalVM Native Image, NativeImageBasics.md](https://github.com/oracle/graal/blob/master/docs/reference-manual/native-image/NativeImageBasics.md), and its compiler has no run-time profile unless a profile-guided build supplies one: GraalVM's own advice for throughput is to build an instrumented image, run it, and rebuild with the profile [Doc: GraalVM Native Image, OptimizationsAndPerformance.md](https://github.com/oracle/graal/blob/master/docs/reference-manual/native-image/OptimizationsAndPerformance.md). It is the right trade for short-lived processes and fast scaling; for a long-running service the JVM's profile-guided C2 ([§2](#2-what-the-jit-does-inlining-devirtualization-intrinsics-and-deoptimization)) is the reason to measure before choosing. The myth comes from start-up benchmarks, which are where native images shine.
- *"If the cache does not fit, the JVM just ignores it, so a stale cache is harmless."* The JVM does continue, but in the lab the refused run used no archive at all, not even the default CDS archive [Lab: AotCacheTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s03/AotCacheTest.java). The belief comes from JEP 483's "issues a warning and ignores the cache", which is true and incomplete.

Questions that drill this section: [Q10.06](#q10-06), [Q10.07](#q10-07), [Q10.08](#q10-08).

## 4. Microbenchmarking with JMH, and why naive timing lies
### The problem it solves

A developer rewrites a hot method that sums order lines with a stream as a plain loop. To prove it is worth merging, they write a `main` method that calls the old version once, then the new one once, each between two `System.nanoTime()` calls, and get a 40× speed-up. The change ships, and the service's latency does not move. Nothing was wrong with the arithmetic; the experiment measured something else. The old version ran first, in the interpreter, while the JVM was still loading classes; the new one ran second, partly compiled. And if the new version's result had not been used, the JIT could have removed the work altogether.

How far apart two timings of the same code can be is easy to show. In the lab, a probe timed the same `checksum` call over an `int[]` of 200,000 elements twelve times in a row. Across 7 runs the first round took a median of 2.83 ms and the last 0.17 ms, about 17 times less, with no code change in between; in 5 of the 7 runs a later round (in the run shown under Code, the third) was slower still than the first, because the JVM was compiling and replacing code while the rounds ran (7 manual runs, 2026-12-11, 4 CPUs; the test asserts only that every round ran and printed a time) [Lab: NaiveTimingTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s04/NaiveTimingTest.java). A single timing taken at the wrong moment can show any ratio. **JMH**, the Java Microbenchmark Harness, is the OpenJDK project's tool for building, running and analysing benchmarks of Java code [Doc: JMH 1.37 README](https://github.com/openjdk/jmh/blob/1.37/README.md), and it exists because these mistakes are easy to make and hard to see.

### Mental model

Back to the warehouse of [§1](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation). A consultant wants to know how long one procedure takes, and times the first box of the morning with a stopwatch. That box was handled by a clerk reading the binder; an hour later a machine does it, and the stopwatch never saw the machine. Worse, the expert who builds the machines is lazy in a clever way: if nobody ever collects a procedure's result, the machine skips the procedure, and if the same question always comes in with the same numbers, the machine prints the answer it worked out once. The stopwatch then times a machine that does nothing.

JMH is a fair trial protocol. Each trial runs in a freshly built warehouse (a **fork**, a new JVM), so machines built for one procedure do not shape the next. The clock starts only after a long enough morning for the machines to be built (**warm-up iterations**), then many repetitions are timed (**measurement iterations**). Every result must be handed to an inspector who keeps it (the **`Blackhole`**), and the inputs come from a drawer the expert cannot see into (a **`@State`** object), so nothing can be skipped or precomputed. The report says how sure it is (the **error**).

```mermaid
flowchart LR
    B["benchmark JAR or test class path"] --> F1["fork 1: new JVM"]
    F1 --> W1["warm-up iterations (discarded)"] --> M1["measurement iterations (kept)"]
    B --> F2["fork 2: new JVM"]
    F2 --> W2["warm-up iterations (discarded)"] --> M2["measurement iterations (kept)"]
    M1 --> S["score = mean of all kept iterations"]
    M2 --> S
    S --> E["± error: 99.9% confidence interval"]
```

What to notice: JMH does not make the JIT behave; it makes the experiment fair (fresh JVMs, discarded warm-up, consumed results, opaque inputs) and tells you how uncertain the result is.

The traps a hand-written timing loop falls into, and what JMH does against each:

| Trap | What the JVM does | JMH's defence |
|---|---|---|
| No warm-up | the first calls run in the interpreter and C1 code, later ones in C2 code ([§1](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation)) | warm-up iterations, discarded from the score |
| Timing loop inside `main` | the long-running loop is compiled with on-stack replacement, a different compiled version from the one ordinary calls use ([§1](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation)) | the generated harness calls the benchmark method, so it is compiled as a normal method |
| Unused result | dead-code elimination removes the work | returned values go to a `Blackhole`; explicit `Blackhole.consume` for several values |
| Constant input | constant folding computes the result once | inputs read from non-final fields of `@State` objects |
| Repetitions inside the benchmark | unrolling and hoisting across iterations make one operation look cheaper the more you repeat it | one operation per `@Benchmark` call; JMH does the looping |
| Several benchmarks in one JVM | one benchmark's type profile shapes the code of the next ([§2](#2-what-the-jit-does-inlining-devirtualization-intrinsics-and-deoptimization)) | each benchmark runs in its own forks |
| GC pauses | a collection lands in whichever variant is running when the heap fills | many iterations and forks, an error estimate, `-prof gc` to show allocation |
| Timer resolution | `nanoTime` changes less often than every nanosecond | operations are counted over a whole iteration, not timed one by one |

Rows: [Doc: JMH samples 08 to 12, 1.37](https://github.com/openjdk/jmh/tree/1.37/jmh-samples/src/main/java/org/openjdk/jmh/samples) [Src: JDK 25, System.java](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/System.java); each row is detailed below.

### How it actually works

**Why a hand-written timer lies.** Every trap in the table is the JIT doing its job. Warm-up is [§1](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation)'s subject: code moves from the interpreter to C1 and then to C2 as counters cross thresholds, so the same call gets faster while you time it, and a long loop in `main` is compiled by on-stack replacement into a version entered at the loop header, which is not the version later calls of the method run. Dead-code elimination and constant folding are [§2](#2-what-the-jit-does-inlining-devirtualization-intrinsics-and-deoptimization)'s optimizations seen from the other side. The JMH samples name them: a computation whose result is not used is "optimized away", and a computation whose inputs the JVM can predict can be moved "outside of the internal JMH loop", which is why inputs must come from non-final instance fields of state objects [Doc: JMHSample_08_DeadCode](https://github.com/openjdk/jmh/blob/1.37/jmh-samples/src/main/java/org/openjdk/jmh/samples/JMHSample_08_DeadCode.java) [Doc: JMHSample_10_ConstantFold](https://github.com/openjdk/jmh/blob/1.37/jmh-samples/src/main/java/org/openjdk/jmh/samples/JMHSample_10_ConstantFold.java). Looping inside the benchmark to "amortize the call overhead" makes it worse: the sample that does it reports a per-addition cost that falls as the repetition count grows, until it is below what the hardware can do, because the loop is unrolled and the measured operation hoisted out of it [Doc: JMHSample_11_Loops](https://github.com/openjdk/jmh/blob/1.37/jmh-samples/src/main/java/org/openjdk/jmh/samples/JMHSample_11_Loops.java). Running several benchmarks in one JVM mixes their profiles: two implementations of one interface measured one after the other turn a monomorphic call site into a bimorphic one, and the second measurement, and a repeat of the first, are slower for reasons that have nothing to do with the code under test [Doc: JMHSample_12_Forking](https://github.com/openjdk/jmh/blob/1.37/jmh-samples/src/main/java/org/openjdk/jmh/samples/JMHSample_12_Forking.java).

The clock itself has limits. `System.nanoTime()` "can only be used to measure elapsed time"; it "provides nanosecond precision, but not necessarily nanosecond resolution", with no promise beyond being at least as good as `currentTimeMillis()`, whose granularity "depends on the underlying operating system", in units of tens of milliseconds on many systems [Src: JDK 25, System.java](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/System.java). So timing one fast call, with either clock, measures the timer more than the call.

**What JMH generates.** A benchmark is a public method annotated `@Benchmark`. At compile time JMH's annotation processor (`jmh-generator-annprocess`) writes a harness class for each benchmark method in a `jmh_generated` package and lists them in `META-INF/BenchmarkList`; the generated stub for the default modes reads `System.nanoTime()` once, calls the benchmark method in a loop until the harness says the iteration time is over, passes every returned value to a `Blackhole`, counts the calls, and reads the clock once more [Src: JMH 1.37, BenchmarkGenerator.java](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/generators/core/BenchmarkGenerator.java). The lab build's `DeadCodeBenchmark_returned_jmhTest`, generated from [`DeadCodeBenchmark`](../labs/jvm/src/test/java/dev/interview/jvm/m10/s04/DeadCodeBenchmark.java) under `target/generated-test-sources`, has exactly that shape. That loop is where the timer-resolution and per-call overhead problems go away: the clock is read twice per iteration, not twice per call.

**Forks, iterations, modes.** Without annotations or options, JMH 1.37 runs each benchmark in 5 forks, each with 5 warm-up iterations and 5 measurement iterations of 10 s, on 1 thread, in `Throughput` mode [Src: JMH 1.37, Defaults.java](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/runner/Defaults.java). A fork is a new JVM: forking stops profiles from mixing, and "aggregates the results across several JVM launches", which is the only way to see run-to-run variance (one JVM can settle on a different compiled shape from another) [Doc: JMHSample_13_RunToRun](https://github.com/openjdk/jmh/blob/1.37/jmh-samples/src/main/java/org/openjdk/jmh/samples/JMHSample_13_RunToRun.java). In the lab, two forks of one benchmark recorded two different process IDs, neither of them the test JVM's [Lab: JmhRunTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s04/JmhRunTest.java). The four modes are `Throughput` (operations per unit of time), `AverageTime` (time per operation, the inverse with a different aggregation), `SampleTime` (randomly samples the time of individual calls, and reports percentiles such as `p0.99` [Src: JMH 1.37, SampleTimeResult.java](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/results/SampleTimeResult.java)) and `SingleShotTime` (one call per iteration, "useful to estimate the 'cold' performance") [Src: JMH 1.37, Mode.java](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/annotations/Mode.java).

**State and fixtures.** A class annotated `@State` holds the benchmark's inputs. Its scope says who shares an instance: `Scope.Thread`, one instance per worker thread; `Scope.Benchmark`, one instance shared by all threads; `Scope.Group`, one instance per thread group of an asymmetric benchmark [Src: JMH 1.37, Scope.java](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/annotations/Scope.java). `@Setup` and `@TearDown` methods run outside the measured time at a `Level`: `Trial` (the default: once per fork's run of the benchmark), `Iteration`, or `Invocation`, around every single call, which the Javadoc fences with four warnings and limits to benchmarks taking more than a millisecond per call, because timestamping every call distorts the result [Src: JMH 1.37, Level.java](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/annotations/Level.java) [Src: JMH 1.37, Setup.java](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/annotations/Setup.java). `@Param` on a state field runs the benchmark once per listed value (input sizes, implementations).

**Results and the `Blackhole`.** Returning a value is enough for one result: the generated stub consumes it [Doc: JMHSample_08_DeadCode](https://github.com/openjdk/jmh/blob/1.37/jmh-samples/src/main/java/org/openjdk/jmh/samples/JMHSample_08_DeadCode.java). For several results, the method takes a `Blackhole` parameter and calls `consume` for each, or combines them into one return value [Doc: JMHSample_09_Blackholes](https://github.com/openjdk/jmh/blob/1.37/jmh-samples/src/main/java/org/openjdk/jmh/samples/JMHSample_09_Blackholes.java). The lab ran the two variants of `Math.log(x)`, one discarding the result and one returning it: the discarded one scored more than three times less time per operation in each test run, which the test asserts as a deliberately wide margin [Lab: JmhRunTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s04/JmhRunTest.java); a longer manual run (2 forks × 5 iterations of 1 s, 2026-12-11) gave 0.268 ± 0.004 ns/op against 5.145 ± 0.113 ns/op, the first being the cost of an empty call.

How a `Blackhole` keeps a value alive has changed. JMH 1.37 first checks whether the JVM accepts `-XX:CompileCommand=blackhole,…`; if it does, it starts each fork with `-XX:+UnlockExperimentalVMOptions` and a compile command that makes `Blackhole.consumeCompiler` a *compiler blackhole*, and prints a note asking for "extra caution" and for comparisons made only in the same Blackhole mode; otherwise it falls back to a Java implementation that the JIT is told not to inline [Src: JMH 1.37, CompilerHints.java](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/runner/CompilerHints.java). In HotSpot 25 the `blackhole` compile command [Experimental in Java 25: -XX:+UnlockExperimentalVMOptions] applies only to static, `void`, empty methods, and C2 replaces such a call with a node that keeps the arguments alive and does nothing else, so the computation must happen but no call is made [Src: HotSpot jdk-25-ga, compilerOracle.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compilerOracle.cpp) [Src: HotSpot jdk-25-ga, library_call.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/opto/library_call.cpp). On the lab's JDK 25, JMH printed `Blackhole mode: compiler (auto-detected…)`; with the Java fallback forced (`-Djmh.blackhole.mode=FULL_DONTINLINE`) the returning `Math.log` benchmark scored 6.010 ± 0.087 ns/op instead of 5.145 (one manual run each, 2026-12-11), which is exactly why JMH warns against comparing across modes.

**The score and its error.** For time-based modes the score is the mean of all measurement iterations of all forks, and the error is the half-width of a 99.9% confidence interval computed with Student's t distribution: t × standard deviation / √n. With two samples or fewer JMH reports no error at all (`NaN`) [Src: JMH 1.37, Result.java](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/results/Result.java) [Src: JMH 1.37, AbstractStatistics.java](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/util/AbstractStatistics.java); in the lab, two measurement iterations in one fork gave a `NaN` error and three gave a finite one [Lab: JmhRunTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s04/JmhRunTest.java). Read two scores together with their errors: when the intervals overlap, this run has not shown a difference; when they are far apart, it has shown one on this machine, with this JVM and these inputs, and nothing more.

**Profilers.** `-prof <name>` (or `addProfiler` in the API) attaches a profiler to every fork. JMH 1.37 ships `gc`, `stack`, `comp`, `cl`, `jfr`, `async`, `mempool`, `pauses`, `safepoints` and, the Linux `perf`-based `perf`, `perfnorm`, `perfasm` and `perfc2c`, plus `xperfasm` (Windows) and `dtraceasm` (DTrace); `-lprof` lists the profilers and exits [Src: JMH 1.37, ProfilerFactory.java](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/profile/ProfilerFactory.java). The one to use first is `gc`: it reads the JVM's per-thread allocated-bytes counter around each iteration and reports `gc.alloc.rate.norm`, bytes allocated per operation, which, unlike time, does not depend on machine speed; when nothing at all was allocated it omits the line [Src: JMH 1.37, GCProfiler.java](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/profile/GCProfiler.java). In the lab, summing 1,000 numbers from an `int[]` allocated less than one byte per operation and reducing a `List<Integer>` with `stream().reduce(0, Integer::sum)` more than 1,000 [Lab: JmhRunTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s04/JmhRunTest.java); the manual run measured 15,896 B/op, close to one small object per element, because every partial sum above 127 is a new `Integer` (the cache covers -128 to 127 [Src: JDK 25, Integer.java](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Integer.java); [01 §13](01-java-oop-fundamentals.md#13-wrappers-autoboxing-and-the-integer-cache)). That is the allocation [05 §6](05-java-lambdas-streams-optional.md#6-primitive-streams-flatmap-mapmulti-and-reduce-vs-collect) warns about, now measured; where it comes from in a real service is [§6](#6-profiling-with-jdk-flight-recorder-and-mission-control)'s allocation profiling.

**How to run JMH in a project.** The README's recommended setup is a separate Maven project, generated from the `jmh-java-benchmark-archetype`, that depends on the application's JARs and builds a self-contained `target/benchmarks.jar`; running benchmarks inside an existing project or an IDE is possible but "setup is more complex and the results are less reliable", and the IDE's environment is "uncontrolled" [Doc: JMH 1.37 README](https://github.com/openjdk/jmh/blob/1.37/README.md). Either way the annotation processor must run when the benchmarks compile, or no harness classes and no `BenchmarkList` exist. This guide's lab instead starts benchmarks from JUnit tests through `org.openjdk.jmh.runner.Runner`, with short iterations and assertions on structure only: that verifies behavior (what is removed, what allocates, what forks), never speed.

**What a microbenchmark answers.** It measures the cost of one operation under controlled, repeated, warmed-up conditions: which of two ways to build a key allocates less, whether a cache lookup costs nanoseconds or microseconds. It cannot tell you a service's latency under load, where queueing, contention, I/O, GC under the real allocation rate and the real mix of call-site types dominate; that takes a load test against the real service and a profile of production ([§6](#6-profiling-with-jdk-flight-recorder-and-mission-control), with percentiles and dashboards in [44](44-observability-logging-metrics-slos.md) and cross-tier bottleneck drills in [54](54-architect-production-scenarios.md)).

| Criterion | Naive `nanoTime` loop | JMH benchmark | Load test | Production profile (JFR, async-profiler) |
|---|---|---|---|---|
| Warm-up control | none: rounds mix interpreter, C1 and C2 code | warm-up iterations discarded, forks | the test's ramp-up; the service warms as in production | the service is already warm, except right after a deploy |
| Protection against dead code and constant folding | none | `Blackhole`, `@State` inputs | not an issue: real requests use their results | not an issue |
| Realism | low: one call shape, one JVM state | low by design: one operation, isolated | high for the scenario scripted | highest: real traffic, real data |
| Answers | nothing reliable | "how much does this operation cost, and how sure are we?" | "what latency and throughput at this load, and where does it saturate?" | "where does this service spend CPU and allocation now?" |
| Cost | cheap, and misleading | moderate: careful writing and a review | high: an environment, scenarios and test data | low once the tooling is in place; data only after the code ships |

### Code

The approach: check each claim of this section by running JMH itself from a test, through `Runner`, with short settings, and assert only what does not depend on the machine: that a result exists, that one variant allocates and the other does not, that two forks are two processes, and one deliberately wide ratio for dead code.

1. Write the naive timer as a child main and run it in its own JVM, to show the round-to-round spread.
2. Write each benchmark as a small class in test sources, with its inputs in a `@State` object.
3. Build JMH options in one place (`ShortRuns`): one fork, two warm-up and three measurement iterations of 300 ms, the report written to a temporary file.
4. Run, read `RunResult`s, and assert structure.

The naive timer every team writes once:

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m10/s04/NaiveTimingProbe.java
    public static void main(String[] args) {
        int[] data = new int[SIZE];
        for (int i = 0; i < SIZE; i++) {
            data[i] = i % 1_000;
        }
        long sink = 0;
        for (int round = 1; round <= ROUNDS; round++) {
            long start = System.nanoTime();
            sink += checksum(data);
            long elapsed = System.nanoTime() - start;
            System.out.println("round " + round + " " + elapsed);
        }
        System.out.println("sink " + sink); // uses the results, so the JIT cannot drop the calls
    }
```

What it printed in one run (2026-12-11, nanoseconds; rounds 5 to 11 cut, all between 158,632 and 179,250):

```text
round 1 2793029
round 2 370287
round 3 2881022
round 4 1560591
round 12 158662
```

The dead-code pair. The input is a non-final field of the state object, so neither variant can be folded; only the use of the result differs:

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m10/s04/DeadCodeBenchmark.java
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class DeadCodeBenchmark {

    private double x = Math.PI;

    @Benchmark
    public void discarded() {
        Math.log(x); // the result is unused: C2 may remove the call entirely
    }

    @Benchmark
    public double returned() {
        return Math.log(x); // JMH consumes the returned value in a Blackhole
    }
}
```

The allocation pair, with the inputs built by a `Trial`-level `@Setup`, outside the measured time:

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m10/s04/AllocationBenchmark.java
    @Param({"1000"})
    private int size;

    private int[] array;
    private List<Integer> boxed;

    @Setup
    public void fill() {
        array = IntStream.range(0, size).toArray();
        boxed = IntStream.range(0, size).boxed().toList();
    }

    @Benchmark
    public long primitiveLoop() {
        long sum = 0;
        for (int value : array) {
            sum += value;
        }
        return sum;
    }

    @Benchmark
    public Integer boxedStream() {
        return boxed.stream().reduce(0, Integer::sum); // each partial sum above 127 is a new Integer
    }
```

Running it from a test with the `gc` profiler and asserting bytes per operation, which is stable across machines where time is not:

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m10/s04/JmhRunTest.java
    void gcProfilerSeparatesAllocatingCode(@TempDir Path workDir) throws Exception {
        Collection<RunResult> results = new Runner(ShortRuns.of(AllocationBenchmark.class, workDir)
                        .addProfiler("gc")
                        .build())
                .run();

        assertThat(bytesPerOperation(results, "primitiveLoop")).isLessThan(1.0);
        assertThat(bytesPerOperation(results, "boxedStream")).isGreaterThan(1_000.0);
    }
```

The summary JMH printed for both classes in a longer manual run (`java -cp <test class path> org.openjdk.jmh.Main 'DeadCodeBenchmark|AllocationBenchmark' -f 2 -wi 3 -w 1s -i 5 -r 1s -prof gc`, 2026-12-11, 4 CPUs; `gc.alloc.rate`, `gc.count` and `gc.time` lines cut). `Cnt` is 10 because 2 forks × 5 iterations were kept; the cut `gc.count` lines showed 118 collections during the boxed stream's measurement and none during the loop's:

```text
Benchmark                                           (size)  Mode  Cnt      Score     Error  Units
AllocationBenchmark.boxedStream                       1000  avgt   10      3.734 ±   0.229  us/op
AllocationBenchmark.boxedStream:gc.alloc.rate.norm    1000  avgt   10  15896.026 ±   0.002   B/op
AllocationBenchmark.primitiveLoop                     1000  avgt   10      0.046 ±   0.001  us/op
AllocationBenchmark.primitiveLoop:gc.alloc.rate.norm  1000  avgt   10     ≈ 10⁻³             B/op
DeadCodeBenchmark.discarded                            N/A  avgt   10      0.268 ±   0.004  ns/op
DeadCodeBenchmark.returned                             N/A  avgt   10      5.145 ±   0.113  ns/op
```

In a real project the README's commands build and run the uber-JAR; the options are those of `java -jar target/benchmarks.jar -h` [Doc: JMH 1.37 README](https://github.com/openjdk/jmh/blob/1.37/README.md) [Src: JMH 1.37, CommandLineOptions.java](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/runner/options/CommandLineOptions.java):

```bash
# Generate a benchmark project, build it, run it
mvn archetype:generate -DinteractiveMode=false -DarchetypeGroupId=org.openjdk.jmh \
    -DarchetypeArtifactId=jmh-java-benchmark-archetype -DgroupId=org.sample -DartifactId=test -Dversion=1.0
cd test && mvn clean verify
# Run matching benchmarks: 3 forks, 5 warm-up and 5 measurement iterations, GC profiler, JSON results for CI
java -jar target/benchmarks.jar 'SumBenchmark' -f 3 -wi 5 -i 5 -prof gc -rf json -rff results.json
# List the profilers this machine supports
java -jar target/benchmarks.jar -lprof
```

### Failure modes and operations

- **A benchmark that measures nothing.** A result left unused, an input stored in a `static final` constant or a local literal, or a loop around the operation inside the benchmark all let C2 remove or hoist the work, and the score looks excellent [Doc: JMHSample_10_ConstantFold](https://github.com/openjdk/jmh/blob/1.37/jmh-samples/src/main/java/org/openjdk/jmh/samples/JMHSample_10_ConstantFold.java) [Doc: JMHSample_11_Loops](https://github.com/openjdk/jmh/blob/1.37/jmh-samples/src/main/java/org/openjdk/jmh/samples/JMHSample_11_Loops.java). The symptom is a time per operation close to an empty method's (about 0.27 ns in the lab's manual run) or one that falls as the input grows. Evidence: an empty `baseline` benchmark next to the real one, and, for the doubtful cases, the generated code (`-prof perfasm` on Linux).
- **One fork, or forks turned off.** With `-f 1` the result reflects one JVM's compiled shape, and the error says nothing about run-to-run variance; with `-f 0` the benchmarks share the harness JVM and their profiles mix [Doc: JMHSample_12_Forking](https://github.com/openjdk/jmh/blob/1.37/jmh-samples/src/main/java/org/openjdk/jmh/samples/JMHSample_12_Forking.java) [Doc: JMHSample_13_RunToRun](https://github.com/openjdk/jmh/blob/1.37/jmh-samples/src/main/java/org/openjdk/jmh/samples/JMHSample_13_RunToRun.java). Keep several forks for any number you will act on.
- **Reading scores without errors.** Two scores whose intervals overlap are not a result. Too few iterations give no error at all (`NaN` with two samples or fewer) [Src: JMH 1.37, AbstractStatistics.java](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/util/AbstractStatistics.java) [Lab: JmhRunTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s04/JmhRunTest.java), and a large error is a finding in itself: noise from the machine, or a benchmark whose behavior changes between iterations (a growing collection, a cache that fills).
- **A noisy machine.** Other processes, a laptop on battery, CPU frequency changes and a CI runner shared with other jobs all move the score; the README calls the IDE an "uncontrolled environment" for the same reason [Doc: JMH 1.37 README](https://github.com/openjdk/jmh/blob/1.37/README.md). The error bar catches only the noise that varies inside the run. Compare variants in the same session on the same machine, and treat a number from a CI runner as a trend, not a fact.
- **Comparing across Blackhole modes or JVMs.** The same benchmark scored 5.145 ns/op with compiler blackholes and 6.010 ns/op with the Java fallback (manual runs, 2026-12-11), and JMH itself says the difference "can be very significant" [Src: JMH 1.37, CompilerHints.java](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/runner/CompilerHints.java). A stored baseline from another JDK, or from a machine where compiler blackholes were not detected, is not comparable; record the header lines (`# VM version`, `# Blackhole mode`) with every result.
- **`Level.Invocation` on a fast method.** A setup around every call means a timestamp around every call; for calls below a millisecond the timer and the synchronization dominate what is measured [Src: JMH 1.37, Level.java](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/annotations/Level.java).
- **A benchmark that is too clean.** A benchmark that feeds one implementation through an interface measures an inlined monomorphic call; production, with three implementations at that call site, runs a virtual call ([§2](#2-what-the-jit-does-inlining-devirtualization-intrinsics-and-deoptimization)). Likewise a benchmark with a small, cache-friendly input hides memory effects. Choose `@Param` values and inputs from production shapes.
- **Under load, a microbenchmark is silent.** It runs one operation on an idle machine, so it says nothing about contention, queueing, pool sizes or GC under the real allocation rate; JMH can run several threads (`-t`) [Src: JMH 1.37, CommandLineOptions.java](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/runner/options/CommandLineOptions.java), which shows contention on one shared object, not a service's behavior. That is a load test's job (the trade-off table above).
- **Configuration, observability and deployment.** JMH 1.37 on Java 24 and later prints a `sun.misc.Unsafe` deprecation warning in every fork, because JMH uses those memory-access methods and the JDK warns on their first use since Java 24 [Doc: JEP 498](https://openjdk.org/jeps/498); it is noise, not a benchmark problem. Machine-readable results (`-rf json -rff <file>`) let CI keep a history per benchmark, which is the useful form of a benchmark in a pipeline: a trend on one dedicated machine, reviewed by a person, rather than a pass/fail threshold on a shared runner. Benchmarks belong in their own Maven module or project, so they never ship in the application JAR [Doc: JMH 1.37 README](https://github.com/openjdk/jmh/blob/1.37/README.md).

### Best practices and anti-patterns

- Do write benchmarks with JMH, never with a `nanoTime` loop in `main`, because the loop mixes interpreter, C1 and C2 code in its rounds (about 17 times apart in the lab) and has no protection against dead-code elimination or constant folding [Lab: NaiveTimingTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s04/NaiveTimingTest.java) [Lab: JmhRunTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s04/JmhRunTest.java).
- Do return the result of every `@Benchmark` method, or `consume` each value in a `Blackhole`, because an unused result lets the JIT delete the work being measured [Doc: JMHSample_08_DeadCode](https://github.com/openjdk/jmh/blob/1.37/jmh-samples/src/main/java/org/openjdk/jmh/samples/JMHSample_08_DeadCode.java).
- Do keep inputs in non-final fields of a `@State` object, filled in `@Setup`, because literals and `static final` constants let the JIT fold the computation into a constant [Doc: JMHSample_10_ConstantFold](https://github.com/openjdk/jmh/blob/1.37/jmh-samples/src/main/java/org/openjdk/jmh/samples/JMHSample_10_ConstantFold.java).
- Do measure one operation per call and let JMH loop, because a loop inside the benchmark is unrolled and hoisted and makes the operation look cheaper the more it repeats [Doc: JMHSample_11_Loops](https://github.com/openjdk/jmh/blob/1.37/jmh-samples/src/main/java/org/openjdk/jmh/samples/JMHSample_11_Loops.java).
- Do keep several forks and enough iterations for an error, and report every score with its error and the JVM and Blackhole mode lines, because one JVM's compiled shape is not the next one's and two scores without errors cannot be compared [Doc: JMHSample_13_RunToRun](https://github.com/openjdk/jmh/blob/1.37/jmh-samples/src/main/java/org/openjdk/jmh/samples/JMHSample_13_RunToRun.java) [Src: JMH 1.37, AbstractStatistics.java](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/util/AbstractStatistics.java).
- Do run `-prof gc` on every benchmark and read `gc.alloc.rate.norm` before the time, because bytes per operation is structural and machine-independent, while time is neither, and allocation is usually what a "faster" variant really removed [Src: JMH 1.37, GCProfiler.java](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/profile/GCProfiler.java) [Lab: JmhRunTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s04/JmhRunTest.java).
- Do benchmark with production-shaped inputs (`@Param` sizes, the real mix of implementations behind an interface), because a monomorphic, cache-sized benchmark measures code that production never runs ([§2](#2-what-the-jit-does-inlining-devirtualization-intrinsics-and-deoptimization)).
- Do start from a profile of the real service, and benchmark only what the profile shows to be hot, because a micro-optimization of code that takes 0.1% of the time cannot move latency, however good its benchmark looks ([§6](#6-profiling-with-jdk-flight-recorder-and-mission-control)).
- Do not use `Level.Invocation` for operations shorter than a millisecond, because the per-call timestamps and synchronization become the measurement [Src: JMH 1.37, Level.java](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/annotations/Level.java).

The section has no **Security:** item: a benchmark runs on a developer's or a benchmark machine with synthetic inputs, and the only shipped artifact it could affect, the application JAR, is kept free of it by the separate-module practice above.

### Misconceptions and traps

- *"More iterations fix a bad benchmark."* They make a wrong number more precise: a benchmark whose result is discarded measures an empty method in every iteration, and a smaller error only makes it more convincing [Lab: JmhRunTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s04/JmhRunTest.java) [Doc: JMHSample_08_DeadCode](https://github.com/openjdk/jmh/blob/1.37/jmh-samples/src/main/java/org/openjdk/jmh/samples/JMHSample_08_DeadCode.java). The myth comes from statistics, where more samples reduce noise; here the error is not noise but a different experiment.
- *"JMH results transfer to production."* A JMH score is the cost of one operation in an isolated, warmed-up JVM on one machine; production adds contention, the real allocation rate and GC, I/O and the real type mix at call sites, so a 2× win in a benchmark can be 0% of a request's latency [Doc: JMH 1.37 README](https://github.com/openjdk/jmh/blob/1.37/README.md) ("we only promise to make avoiding [pitfalls] easier, not avoiding them completely"). The belief comes from treating a careful tool as a guarantee; JMH makes the measurement honest, not relevant.
- *"`Blackhole` makes the code slower, so the result is wrong."* Consuming a value costs something, and the cost differs between compiler blackholes and the Java fallback (5.1 vs 6.0 ns/op for the lab's `Math.log` in manual runs); it is the price of measuring work that is actually done, and it is the same for every variant measured in the same mode [Src: JMH 1.37, CompilerHints.java](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/runner/CompilerHints.java). The alternative, letting the result go unused, measures nothing at all. The myth comes from seeing the `Blackhole` as instrumentation added to the code rather than as the part that makes the code exist.
- *"`System.nanoTime()` is precise to the nanosecond."* Its precision is the nanosecond, its resolution is not promised beyond `currentTimeMillis()`'s, and it measures only elapsed time inside one JVM [Src: JDK 25, System.java](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/System.java). The confusion between precision (the unit) and resolution (how often the value changes) is the source; JMH sidesteps it by timing whole iterations.
- *"Warm-up is a fixed number of calls, say 10,000."* When a method reaches each tier depends on per-tier thresholds, the compile queue and the number of compiler threads ([§1](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation)), and in the lab a later round was sometimes slower than the first because code was still being replaced [Lab: NaiveTimingTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s04/NaiveTimingTest.java). JMH's warm-up is time-based (10 s per iteration by default) [Src: JMH 1.37, Defaults.java](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/runner/Defaults.java), and the iteration scores, not a call count, show when the score has settled. The myth survives from old `CompileThreshold` folklore about the non-tiered JVM.

Questions that drill this section: [Q10.09](#q10-09), [Q10.10](#q10-10), [Q10.11](#q10-11). Exercise: [Exercise 10.1](#ex10-1).

## 5. The diagnostic command-line tools: `jcmd`, `jstack`, `jmap`, `jstat` and `jinfo`
### The problem it solves

It is 03:00 and one pod of the order service answers in 8 seconds instead of 80 ms. There is no debugger attached, no IDE, and restarting the pod would destroy the only evidence: the state of this JVM right now. What you have is a shell inside the container. The questions are concrete. Which flags did this JVM really start with, after the platform team's `JAVA_TOOL_OPTIONS` and the image's defaults were merged? What are its threads doing? Which classes fill the heap? Is it collecting garbage all the time? And which of these questions can you ask without making the incident worse, because some of them stop every application thread while they run?

The JDK ships the answers as command-line tools in its `bin` directory: `jcmd`, which "sends diagnostic command requests to a running Java Virtual Machine", plus the older single-purpose `jstack`, `jmap`, `jinfo`, `jstat` and `jps` [Doc: jcmd man page, JDK 25](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html). Knowing which tool reaches the JVM by which channel, and what each command costs the process it inspects, is what turns them from a list of commands into an incident procedure.

### Mental model

Think of the running JVM as the warehouse of [§1](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation), seen from outside during a shift. On the wall by the entrance hangs a notice board the warehouse keeps up to date by itself: how full each storage area is, how many clean-ups have run. Anyone with access to the building can read it without disturbing anyone (that is `jps` and `jstat`, reading the JVM's performance-data file). Behind the back door there is an intercom, switched off until someone asks for it. A staff member with the right badge (the same operating-system user) leaves a note at the door and knocks; a clerk comes, switches the intercom on, and from then on answers questions (that is the attach mechanism and the `Attach Listener` thread). Some answers come from the clerk's clipboard: the house rules, the opening time (flags, version, uptime). Others need a stocktake: every worker stops where they stand while every box is counted (a class histogram), or photographed shelf by shelf (a heap dump), or while every worker's current task is written down (a thread dump). Those answers are exact, and the whole warehouse stands still while they are produced.

How a tool reaches the JVM for the first time on Linux, as the JDK 25 attach code does it:

```mermaid
sequenceDiagram
    participant T as jcmd (tool process)
    participant FS as file system
    participant S as Signal Dispatcher (target)
    participant A as Attach Listener (target)
    T->>FS: is there /tmp/.java_pid<pid>?
    FS-->>T: no
    T->>FS: create .attach_pid<pid> in the target's working directory
    T->>S: SIGQUIT
    S->>FS: trigger file present and owned by my user?
    S->>A: start the Attach Listener thread
    A->>FS: bind socket /tmp/.java_pid<pid> (owner read/write only)
    T->>A: connect; credentials must match the target's user or be root
    T->>A: "jcmd" operation with "GC.class_histogram"
    A-->>T: streamed reply, then close
```

What to notice: nothing listens until the first tool asks, the request is a signal plus a file only the same user can create, and the channel is a local Unix-domain socket, so attaching works only from the same machine (or container) and the same user. The same `SIGQUIT` without the trigger file makes the JVM print a thread dump to its own standard output instead (`kill -3`) [Src: JDK 25, VirtualMachineImpl.java (Linux)](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.attach/linux/classes/sun/tools/attach/VirtualMachineImpl.java) [Src: HotSpot jdk-25-ga, attachListener_posix.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/os/posix/attachListener_posix.cpp) [Src: HotSpot jdk-25-ga, os.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/os.cpp).

What each task costs, with the `jcmd` command, the older tool that does the same, the "Impact" the `jcmd` man page gives the command, and whether the target's application threads are stopped (only cells checked in the lab or the HotSpot source are filled):

| Task | `jcmd <pid> …` | Older tool | Impact (man page) | Stops the application? |
|---|---|---|---|---|
| Flags in effect | `VM.flags` | `jinfo -flags` | Low | no: the flags are printed directly, without a VM operation |
| Change a manageable flag | `VM.set_flag <flag> <value>` | `jinfo -flag [+\|-]<flag>` | Low | no: the flag is written directly |
| Thread dump | `Thread.print` | `jstack` | Medium | yes: safepoint operations `PrintThreads` and `FindDeadlocks` |
| Heap summary | `GC.heap_info` | none in 25 (`jhsdb jmap --heap` reads a process through the Serviceability Agent) | Medium | no safepoint; takes the heap lock |
| Class histogram | `GC.class_histogram` | `jmap -histo[:live]` | High | yes: safepoint operation `GC_HeapInspection`, after a full GC unless `-all` |
| Heap dump | `GC.heap_dump <file>` | `jmap -dump:…` | High | yes: safepoint operation `HeapDumper`, after a full GC unless `-all` |
| GC utilization over time | none | `jstat -gcutil <pid> <interval>` | (not a `jcmd` command) | no attach at all: reads the performance-data file |
| Native memory | `VM.native_memory` | none | Medium | taught in [§10](#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking) |
| Flight recording | `JFR.start`, `JFR.dump`, `JFR.stop` | none | Low | taught in [§6](#6-profiling-with-jdk-flight-recorder-and-mission-control) |
| Code cache | `Compiler.codecache` | none | Low | [§1](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation) uses it |

Rows: [Doc: jcmd man page, JDK 25](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html) [Doc: JDK 25 Troubleshooting Guide, Diagnostic Tools](https://docs.oracle.com/en/java/javase/25/troubleshoot/diagnostic-tools.html) [Src: HotSpot jdk-25-ga, diagnosticCommand.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/services/diagnosticCommand.cpp) [Lab: HeapWalkCostTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s05/HeapWalkCostTest.java) [Lab: AttachMechanismTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s05/AttachMechanismTest.java); each row is explained below.

### How it actually works

**Two channels: performance data and attach.** HotSpot publishes a set of counters (heap areas, collection counts and times, class-loading and compilation statistics) in a performance-data file, kept in an `hsperfdata_<user>` directory; `-XX:+UsePerfData` is on by default, and turning it off "suppresses the creation of the hsperfdata_userid directories" [Doc: java man page, JDK 25](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html). `jps` "lists the instrumented Java HotSpot VMs" and `jstat` "displays performance statistics for an instrumented Java HotSpot VM": both read those files [Doc: jps man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jps.html) [Doc: jstat man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jstat.html). `jcmd`, `jstack`, `jmap` and `jinfo` use the other channel, the attach mechanism, and send it a named operation: `jcmd` sends `jcmd` with the command line, `jstack` sends `threaddump`, `jmap` sends `inspectheap` or `dumpheap`, `jinfo` sends `setflag` or `printflag`, all dispatched from one table in the target [Src: HotSpot jdk-25-ga, attachListener.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/services/attachListener.cpp). The two channels fail independently: in the lab, a JVM started with `-XX:-UsePerfData` was missing from `jps -q`, `jstat -gcutil` failed with `Could not attach to <pid>`, and `jcmd <pid> VM.version` still answered [Lab: AttachMechanismTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s05/AttachMechanismTest.java).

**The attach handshake.** The Attach API dates from JDK 6 and "allows a tool launched with appropriate operating-system privileges to connect to a running JVM" [Doc: JEP 451](https://openjdk.org/jeps/451). On Linux in JDK 25, the tool looks for the socket `.java_pid<pid>` in the target's temporary directory; if it is absent, the tool creates `.attach_pid<pid>` in the target's working directory (falling back to the temporary directory), sends `SIGQUIT`, and polls for the socket for up to the attach timeout, 10,000 ms by default (`sun.tools.attach.attachTimeout`), sending the signal once more half-way; if the socket never appears it fails with `Unable to open socket file …: target process … doesn't respond within …ms or HotSpot VM not loaded` [Src: JDK 25, VirtualMachineImpl.java (Linux)](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.attach/linux/classes/sun/tools/attach/VirtualMachineImpl.java) [Src: JDK 25, HotSpotVirtualMachine.java](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.attach/share/classes/sun/tools/attach/HotSpotVirtualMachine.java). In the target, the `Signal Dispatcher` thread receives the signal; if the trigger file exists and belongs to the JVM's effective user (or root), it starts the `Attach Listener` thread instead of printing a thread dump. The listener binds a Unix-domain socket, sets its permissions to read and write for the owner only, and for every connection checks that the client's effective user and group match the JVM's, or that the client is root; then it acts as "a simple (single-threaded) server" that reads one request, executes it and streams the reply [Src: HotSpot jdk-25-ga, os.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/os.cpp) [Src: HotSpot jdk-25-ga, attachListener_posix.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/os/posix/attachListener_posix.cpp). In the lab, a fresh JVM had no `/tmp/.java_pid<pid>` and no `Attach Listener` thread; after one `jcmd`, the socket existed with permissions `rw-------` and the thread dump listed `"Attach Listener"` [Lab: AttachMechanismTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s05/AttachMechanismTest.java).

That handshake explains the rules the man pages state. `jcmd` "must be used on the same machine on which the JVM is running, and have the same effective user and group identifiers that were used to launch the JVM" [Doc: jcmd man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html). `-XX:+DisableAttachMechanism` turns it off [Doc: java man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html); in the lab, `jcmd` against such a JVM exited with 1 and `AttachNotSupportedException: The VM does not support the attach mechanism` [Lab: AttachMechanismTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s05/AttachMechanismTest.java). A JVM cannot attach to itself by default since JDK 9 (`-Djdk.attach.allowAttachSelf=true` re-enables it) [Doc: JEP 451](https://openjdk.org/jeps/451), which is why the tools are separate processes; the in-process route is the MXBeans below. In containers, `jps` and `jcmd -l` list only JVMs "not running in a separate docker process" [Doc: jcmd man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html); the Linux attach code resolves the target's process ID inside its PID namespace and reaches its `/tmp` through `/proc/<pid>/root` when it can, but the reliable route is to run the tool inside the same container, as the same user, from the same JDK version, because the tools "aren't supported when using the tools from one JDK version to troubleshoot a different JDK version" [Src: JDK 25, VirtualMachineImpl.java (Linux)](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.attach/linux/classes/sun/tools/attach/VirtualMachineImpl.java) [Doc: java man page, `-XX:+DisableAttachMechanism`](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html).

**`jcmd` and its commands.** `jcmd <pid> help` lists the commands the target supports (58, `help` included, from `AOT.end_recording` to `VM.version`, on JDK 25.0.5.1 in a manual run on 2026-12-12), and `jcmd <pid> help <command>` prints one command's options and its impact. Options use `key` or `key=value` syntax; `0` as the process ID sends the command to every JVM, and a main-class name sends it to every JVM whose main class matches [Doc: jcmd man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html). The commands this module uses:
- `VM.version`, `VM.uptime`, `VM.command_line`, `VM.system_properties`: identity and configuration, impact Low.
- `VM.flags`: "the VM flag options and their current values", Low; `-all` prints every flag the VM supports. Without `-all` it prints the flags that were set by any means, defaults the JVM chose ergonomically included: in the lab, a JVM started with `-Xmx48m` showed `-XX:MaxHeapSize=50331648` next to `-XX:+UseG1GC` and the code-heap sizes it had chosen itself [Lab: JcmdCommandsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s05/JcmdCommandsTest.java).
- `VM.set_flag <flag> <value>`: Low; only manageable flags are writable (below).
- `Thread.print [-l] [-e]`: "all threads with stacktraces", Medium; `-l` adds `java.util.concurrent` locks. It is [§7](#7-thread-dumps-states-deadlocks-and-contention)'s raw material, and `Thread.dump_to_file [-format=json] <file>` writes the same in plain text or JSON ([14](14-concurrency-virtual-threads.md) uses it for virtual threads).
- `GC.heap_info` (Medium), `GC.class_histogram [-all] [-parallel=<n>]` (High), `GC.heap_dump [-all] [-gz=<level>] [-overwrite] <file>` (High; `-gz=1` is "the fastest" and recommended level).
- `VM.native_memory`, `JFR.start`/`JFR.dump`/`JFR.stop`, `Compiler.codecache`: [§10](#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking), [§6](#6-profiling-with-jdk-flight-recorder-and-mission-control), [§1](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation).

Every name, option and impact above is from the JDK 25 man page [Doc: jcmd man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html); the Troubleshooting Guide calls `jcmd` "the recommended tool" over `jmap -dump` and `jmap -histo`, and repeats for `jstack`, `jinfo` and `jmap` that `jcmd` gives "enhanced diagnostics and reduced performance overhead" [Doc: JDK 25 Troubleshooting Guide, Diagnostic Tools](https://docs.oracle.com/en/java/javase/25/troubleshoot/diagnostic-tools.html).

**Which commands stop the application, and why.** A command that must see a consistent heap or every thread's stack runs as a *VM operation* (a task the JVM's VM thread executes on behalf of others), and a VM operation runs at a safepoint unless it says otherwise: `evaluate_at_safepoint()` returns `true` in the base class [Src: HotSpot jdk-25-ga, vmOperation.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/vmOperation.hpp). A safepoint is a point where every Java thread is paused so the VM can work on a frozen heap; how long reaching it takes depends on the application's code ([09 §9](09-jvm-garbage-collection.md#9-safepoints-and-time-to-safepoint)). `Thread.print` executes `VM_PrintThreads` and then `VM_FindDeadlocks`; `GC.class_histogram` executes `VM_GC_HeapInspection`, asking for a full collection first unless `-all` is given; `GC.heap_dump` builds a `HeapDumper` that requests a collection first unless `-all` ("this helps reduces the amount of unreachable objects in the dump"), and its VM operation is a GC operation too [Src: HotSpot jdk-25-ga, diagnosticCommand.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/services/diagnosticCommand.cpp) [Src: HotSpot jdk-25-ga, gcVMOperations.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/gcVMOperations.hpp) [Src: HotSpot jdk-25-ga, heapDumper.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/services/heapDumper.cpp). `VM.flags` and `VM.set_flag` work directly on the flag table, and `GC.heap_info` takes only the heap lock [Src: HotSpot jdk-25-ga, diagnosticCommand.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/services/diagnosticCommand.cpp).

The lab reads the target's own logs to confirm it. With `-Xlog:safepoint`, a histogram, a thread dump and a heap dump left safepoint lines named `GC_HeapInspection`, `PrintThreads`, `FindDeadlocks` and `HeapDumper`. With `-Xlog:gc`, a default histogram logged `Pause Full (Heap Inspection Initiated GC)` and a `-all` histogram logged no collection; a default heap dump logged `Pause Full (Heap Dump Initiated GC)` and a `-all` dump none; the dump file starts with the HPROF header `JAVA PROFILE 1.0.2` [Lab: HeapWalkCostTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s05/HeapWalkCostTest.java). The older `jmap` has the opposite default for histograms: `jmap -histo` sends `-all` (no collection, dead objects counted) and only `jmap -histo:live` asks for the live set, which the man page describes as "counts only live objects" [Src: JDK 25, JMap.java](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.jcmd/share/classes/sun/tools/jmap/JMap.java) [Doc: jmap man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jmap.html). A live histogram is therefore a forced full collection plus a heap walk, at a safepoint; on the lab's 64 MB heap the full collection took about 13 ms and the whole stop about 26 ms (one manual run, 2026-12-12), and both grow with the live heap, which is why a histogram on a large heap is not "free".

**Reading a class histogram.** Each row is a rank, the number of instances, their total *shallow* bytes (each object's own header and fields, never what it references) and the class name, with the module and its version for JDK classes; `[B` is `byte[]`, `[Ljava.lang.Object;` is `Object[]`. Classes "taking the most memory are listed at the top" [Doc: JDK 25 Troubleshooting Guide, Diagnostic Tools](https://docs.oracle.com/en/java/javase/25/troubleshoot/diagnostic-tools.html). In the lab, a child holding 100,000 instances of a small record showed it with 100,000 instances and 2,400,000 bytes, 24 bytes each, behind the `byte[]` and `String` rows of the strings those records point to [Lab: JcmdCommandsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s05/JcmdCommandsTest.java) [Lab: ClassHistogramRowTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s05/ClassHistogramRowTest.java). Because the numbers are shallow, the class that *keeps* memory alive (a cache map, a list) may rank low while the `byte[]` it retains ranks first; finding the owner is [§8](#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)'s retained-size analysis, and two histograms taken minutes apart, compared row by row, are the cheap first step of [Q10.22](#q10-22)'s leak hunt.

**Manageable flags.** A few HotSpot flags are declared `MANAGEABLE`, meaning writable at run time; `HeapDumpOnOutOfMemoryError`, `HeapDumpPath` and `PrintConcurrentLocks` are among them [Src: HotSpot jdk-25-ga, globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/globals.hpp). `jcmd VM.set_flag` and `jinfo -flag` change them; any other flag is refused. In the lab, `VM.set_flag HeapDumpOnOutOfMemoryError true` answered `Command executed successfully` and `VM.flags` then showed `-XX:+HeapDumpOnOutOfMemoryError`; `jinfo -flag -HeapDumpOnOutOfMemoryError` turned it off again; and `VM.set_flag MaxHeapSize …` answered `only 'writeable' flags can be set` and left the heap size unchanged [Lab: JcmdCommandsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s05/JcmdCommandsTest.java). This is how an operator arms a heap dump on a running service that was started without it ([Q10.19](#q10-19) is the policy that makes it unnecessary).

**`jstat`.** `jstat -<option> <pid> [<interval> [<count>]]` prints one line per sample; the interval is in milliseconds unless suffixed with `s` [Doc: jstat man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jstat.html). `-gcutil` gives utilization percentages of the survivor spaces (`S0`, `S1`), eden (`E`), old (`O`), Metaspace (`M`) and compressed class space (`CCS`), then young, full and total collection counts and times (`YGC`, `YGCT`, `FGC`, `FGCT`, `GCT`) [Doc: jstat man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jstat.html). On the lab's JDK 25 the header also had `CGC` and `CGCT` (concurrent cycles and their time, which the man page's `-gcutil` list does not show) and printed `-` for both survivor spaces of an idle G1 heap with no young regions; the test asserts the column names as observed [Lab: JcmdCommandsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s05/JcmdCommandsTest.java) [Lab: JstatSampleTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s05/JstatSampleTest.java). The man page asks you not to write scripts that parse its output, "because the format might change"; for anything automated, read the same numbers through MXBeans or a metrics library (below and [44](44-observability-logging-metrics-slos.md)). `jstat` is the tool to watch a trend live: `O` climbing after every `FGC` is the post-collection occupancy signal of [Q10.21](#q10-21), and `GCT` growing faster than wall time is a collector under pressure ([09 §8](09-jvm-garbage-collection.md#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)).

**`jhsdb`: when the JVM cannot answer.** Every attach command needs the target's `Attach Listener` thread to run it, and the VM operations need the target to reach a safepoint. A JVM that is truly hung may do neither. `jhsdb` uses the Serviceability Agent, which reads the process (or a core file) from outside: `jhsdb jstack|jmap|jinfo --pid <pid>`, or `--exe <java> --core <core file>` after a crash; the Troubleshooting Guide's advice when `jmap` does not respond "because of a hung process" is `jhsdb jmap`. The man page warns that attaching it to a live process "will cause the process to hang and the process will probably crash when the debugger detaches", so it is for a process you have already decided to replace [Doc: jhsdb man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jhsdb.html) [Doc: JDK 25 Troubleshooting Guide, Diagnostic Tools](https://docs.oracle.com/en/java/javase/25/troubleshoot/diagnostic-tools.html).

**`jconsole` and remote JMX.** `jconsole` is a graphical JMX client; a JVM accepts remote JMX connections only when it is started with the `com.sun.management.jmxremote.*` properties, and then "password authentication over the Secure Sockets Layer (SSL) and Transport Layer Security (TLS) is enabled by default", each of which can be switched off separately [Doc: jconsole man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jconsole.html) [Doc: Monitoring and Management Guide 25, JMX](https://docs.oracle.com/en/java/javase/25/management/monitoring-and-management-using-jmx-technology.html). For a Spring Boot service, the HTTP-side equivalents (health, metrics, thread and heap dump endpoints) and their exposure rules are [21](21-spring-boot-actuator-and-operations.md)'s subject.

**The same data in-process: MXBeans.** Inside the JVM, `java.lang.management` and `com.sun.management` expose the same information as platform MXBeans. `ThreadMXBean` returns thread information, CPU times and deadlocked threads ([§7](#7-thread-dumps-states-deadlocks-and-contention)) [Doc: Java 25 API, ThreadMXBean](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/ThreadMXBean.html). `HotSpotDiagnosticMXBean` reads and writes VM options and dumps the heap (`dumpHeap(file, live)`); `setVMOption` throws `IllegalArgumentException` "if the VM option is not writable" [Doc: Java 25 API, HotSpotDiagnosticMXBean](https://docs.oracle.com/en/java/javase/25/docs/api/jdk.management/com/sun/management/HotSpotDiagnosticMXBean.html). In the lab, setting `HeapDumpOnOutOfMemoryError` through it changed the value and its origin to `MANAGEMENT`, and setting `MaxHeapSize` threw `IllegalArgumentException` [Lab: DiagnosticMXBeanTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s05/DiagnosticMXBeanTest.java). And every `jcmd` command is also an operation of the `DiagnosticCommandMBean` (`com.sun.management:type=DiagnosticCommand`), named by lower-casing up to the first dot and camel-casing the rest (`VM.version` → `vmVersion`) [Doc: Java 25 API, DiagnosticCommandMBean](https://docs.oracle.com/en/java/javase/25/docs/api/jdk.management/com/sun/management/DiagnosticCommandMBean.html); the lab invoked `vmVersion` in the test JVM and got the same `JDK 25` text `jcmd` prints [Lab: DiagnosticMXBeanTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s05/DiagnosticMXBeanTest.java). Dashboards read MXBeans through a metrics library, never by scraping tool output; that pipeline is [44](44-observability-logging-metrics-slos.md)'s subject.

### Code

The approach: the lab does what an operator does on a live service. A child JVM builds some state and waits; the test points the real JDK tools at it and asserts what they print, and reads the child's own GC and safepoint logs to see what each command cost it.

1. Start a child main (`DiagnosticTarget`) that keeps 100,000 `Parcel` records reachable, starts one thread named `parcel-sorter-7`, prints `ready` and waits. `m10.support.RunningJvm` returns only after that line, so no tool attaches to a half-built process, and kills the child in `close()`.
2. Run a tool from the test JVM's own `bin` directory with `m10.support.JdkTool`, which removes the container's `*_OPTIONS` variables and writes the tool's output to a file (a histogram can be larger than a pipe holds).
3. Parse histogram rows and `jstat` samples by structure (`ClassHistogramRow`, `JstatSample`), never by position.
4. Assert what does not depend on the machine: counts, names, the presence or absence of a log line.

The child the tools are pointed at:

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m10/s05/DiagnosticTarget.java
    public static void main(String[] args) throws InterruptedException {
        for (int i = 0; i < PARCELS; i++) {
            KEPT.add(new Parcel(i, "zone-" + (i % 8)));
        }
        var never = new CountDownLatch(1);
        Thread worker = new Thread(() -> awaitQuietly(never), WORKER_NAME);
        worker.setDaemon(true);
        worker.start();
        System.out.println(RunningJvm.READY);
        never.await(5, TimeUnit.MINUTES);
        System.out.println("kept " + KEPT.size());
    }
```

A class histogram taken from outside, asserted by class name:

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m10/s05/JcmdCommandsTest.java
    void classHistogramCountsTheKeptInstances(@TempDir Path workDir) throws Exception {
        try (var target = RunningJvm.start(DiagnosticTarget.class, List.of("-Xmx64m"), workDir)) {
            var histogram = JdkTool.jcmd(target.pid(), "GC.class_histogram");

            var parcels = ClassHistogramRow.find(histogram.lines(), Parcel.class.getName())
                    .orElseThrow();
            assertThat(parcels.instances()).isGreaterThanOrEqualTo(DiagnosticTarget.PARCELS);
            assertThat(parcels.rank()).isLessThanOrEqualTo(10);
        }
    }
```

What `jcmd <pid> GC.class_histogram` printed in a manual run against the same child (2026-12-12; rows below 4 cut):

```text
4937:
 num     #instances         #bytes  class name (module)
-------------------------------------------------------
   1:        108791        2791728  [B (java.base@25.0.5.1)
   2:        108714        2609136  java.lang.String (java.base@25.0.5.1)
   3:        100000        2400000  dev.interview.jvm.m10.s05.Parcel
   4:          1468         580144  [Ljava.lang.Object; (java.base@25.0.5.1)
```

The cost of that histogram, read from the target's GC log: one forced full collection with the default, none with `-all`:

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m10/s05/HeapWalkCostTest.java
    void histogramCollectsFirstUnlessAll(@TempDir Path workDir) throws Exception {
        Path gcLog = workDir.resolve("gc.log");
        try (var target = RunningJvm.start(DiagnosticTarget.class, gcLogOptions(gcLog), workDir)) {
            JdkTool.jcmd(target.pid(), "GC.class_histogram");
            long afterLiveHistogram = count(gcLog, HISTOGRAM_GC);

            JdkTool.jcmd(target.pid(), "GC.class_histogram", "-all");

            assertThat(afterLiveHistogram).isEqualTo(1);
            assertThat(count(gcLog, HISTOGRAM_GC)).isEqualTo(1); // -all walked the heap without collecting
        }
    }
```

The target's log during that manual run, with `-Xlog:safepoint,gc` (columns after the first two timings cut): the histogram, a thread dump, then a heap dump:

```text
[2.010s][info][gc] GC(0) Pause Full (Heap Inspection Initiated GC) 12M->8M(34M) 13.476ms
[2.022s][info][safepoint] Safepoint "GC_HeapInspection", Time since last: 1983807089 ns, Reaching safepoint: 3850 ns, At safepoint: 25824088 ns, …
[2.312s][info][safepoint] Safepoint "PrintThreads", Time since last: 285522245 ns, Reaching safepoint: 4890 ns, At safepoint: 4332652 ns, …
[2.312s][info][safepoint] Safepoint "FindDeadlocks", Time since last: 50214 ns, Reaching safepoint: 1812 ns, At safepoint: 7926 ns, …
[4.547s][info][gc       ] GC(1) Pause Full (Heap Dump Initiated GC) 8M->8M(34M) 15.087ms
[4.568s][info][safepoint] Safepoint "HeapDumper", Time since last: 2219882506 ns, Reaching safepoint: 6738 ns, At safepoint: 36508100 ns, …
```

The two channels, separated by one flag:

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m10/s05/AttachMechanismTest.java
    void perfDataIsSeparateFromAttach(@TempDir Path workDir) throws Exception {
        List<String> options = List.of("-Xmx64m", "-XX:-UsePerfData");
        try (var target = RunningJvm.start(DiagnosticTarget.class, options, workDir)) {
            String pid = String.valueOf(target.pid());

            var jps = JdkTool.run("jps", "-q");
            var jstat = JdkTool.run("jstat", "-gcutil", pid);
            var jcmd = JdkTool.jcmd(target.pid(), "VM.version");

            assertThat(jps.lines()).doesNotContain(pid);
            assertThat(jstat.exitCode()).isNotZero();
            assertThat(jstat.text()).contains("Could not attach to " + pid);
            assertThat(jcmd.exitCode()).isZero();
            assertThat(jcmd.text()).contains("JDK 25");
        }
    }
```

`jstat -gcutil <pid> 1s 3` against the default child (G1, `-Xmx64m`, after the histogram's full collection; manual run, 2026-12-12):

```text
  S0     S1     E      O      M     CCS    YGC     YGCT     FGC    FGCT     CGC    CGCT       GCT
     -      -   0.00  38.96  54.66   7.48      0     0.000     1     0.013     0     0.000     0.013
     -      -   0.00  38.96  54.66   7.48      0     0.000     1     0.013     0     0.000     0.013
     -      -   0.00  38.96  54.66   7.48      0     0.000     1     0.013     0     0.000     0.013
```

The incident commands, in the order that costs the target least. The first five do not stop the application; the last two do (the table in Mental model):

```bash
# Inside the container, as the user that runs the JVM, with the JDK that runs it
jcmd -l                                         # or: ps; jcmd lists only JVMs it can see
jcmd <pid> VM.version                           # same JDK major version as your jcmd?
jcmd <pid> VM.flags                             # what the JVM really runs with
jcmd <pid> VM.uptime
jstat -gcutil <pid> 1s 30                       # GC trend for 30 s, without attaching
jcmd <pid> Thread.print -l > threads-$(date +%s).txt    # short safepoint; take 3, a few seconds apart
jcmd <pid> GC.class_histogram > histo-$(date +%s).txt   # full GC + heap walk at a safepoint
# Only on a drained instance, to a volume with room for the live heap:
jcmd <pid> GC.heap_dump -gz=1 /dumps/heap-$(date +%s).hprof.gz
```

Commands: [Doc: jcmd man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html) [Doc: jstat man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jstat.html); costs: [Lab: HeapWalkCostTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s05/HeapWalkCostTest.java).

### Failure modes and operations

- **Attach fails across users or containers.** The socket check compares effective user and group (or root), and the trigger file must belong to the JVM's user, so a `jcmd` run as another user, or from another container without the target's `/tmp`, times out after the attach timeout with `Unable to open socket file … doesn't respond within …ms or HotSpot VM not loaded` [Src: JDK 25, VirtualMachineImpl.java (Linux)](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.attach/linux/classes/sun/tools/attach/VirtualMachineImpl.java) [Src: HotSpot jdk-25-ga, attachListener_posix.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/os/posix/attachListener_posix.cpp). Run the tool inside the target's container as its user (`kubectl exec`, `docker exec --user`); the pod-side mechanics are [49](49-containers-kubernetes-and-aws.md)'s. A slim runtime image without `jcmd` is a deployment decision that removes this option at 03:00: keep the JDK tools in the image, or have a debug image with the same JDK version ready.
- **Attach disabled, or a cleaned `/tmp`.** With `-XX:+DisableAttachMechanism`, `jcmd`, `jstack`, `jmap` and `jinfo` all fail at once [Lab: AttachMechanismTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s05/AttachMechanismTest.java); `kill -3 <pid>` still prints a thread dump to the JVM's standard output, which in a container goes to the container log [Src: HotSpot jdk-25-ga, os.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/os.cpp). A job that deletes old files from `/tmp` can remove the socket of a JVM that was attached earlier; HotSpot checks for that case on the next `SIGQUIT` and restarts the listener [Src: HotSpot jdk-25-ga, os.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/os.cpp).
- **`jps` shows nothing, `jstat` cannot find the JVM.** The JVM runs with `-XX:-UsePerfData`, or the tool cannot see the target's performance-data directory because the JVM runs in another container [Lab: AttachMechanismTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s05/AttachMechanismTest.java) [Doc: jps man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jps.html). Find the PID with `ps` and use `jcmd`; the absence from `jps` does not mean the JVM is not running.
- **Tools from another JDK version.** Not supported across versions [Doc: java man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html); a mismatch can fail outright or attach and offer commands the target does not have. Use the target's own `bin` (`jcmd <pid> VM.version` tells you which it is, or `ls -l /proc/<pid>/exe` on Linux).
- **Commands that need a safepoint stall when threads cannot reach one.** A histogram, a heap dump and a thread dump all wait for every thread to stop; under a long time-to-safepoint (a counted loop without safepoint polls, [09 §9](09-jvm-garbage-collection.md#9-safepoints-and-time-to-safepoint)) the command hangs and so does the application, and a JVM that cannot reach a safepoint at all cannot answer them. That is `jhsdb`'s case, with its warning about crashing the process [Doc: jhsdb man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jhsdb.html).
- **Under load, heap walks hurt.** A live histogram is a full collection plus a heap walk while every request waits, and a heap dump is the same plus writing every object to disk; both grow with the live heap [Src: HotSpot jdk-25-ga, diagnosticCommand.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/services/diagnosticCommand.cpp) [Lab: HeapWalkCostTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s05/HeapWalkCostTest.java). On a service behind a load balancer, the stop shows up as a latency spike, then health-check failures and retries piling onto the other instances. Take them from an instance removed from rotation, or accept the pause knowingly; the Production scenario below is what happens otherwise.
- **Configuration, observability and deployment.** Configuration: `HeapDumpOnOutOfMemoryError` and `HeapDumpPath` are manageable and can be armed on a running JVM with `VM.set_flag` [Lab: JcmdCommandsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s05/JcmdCommandsTest.java) [Src: HotSpot jdk-25-ga, globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/globals.hpp); a value set that way is lost on restart, so the policy belongs in the launch command ([Q10.19](#q10-19)). Observability: the target's `-Xlog:safepoint` and `-Xlog:gc` show what each command cost; JFR records safepoints too ([§6](#6-profiling-with-jdk-flight-recorder-and-mission-control); the safepoint side is [09 §9](09-jvm-garbage-collection.md#9-safepoints-and-time-to-safepoint)). Deployment: a heap dump is written by the target, so the path is resolved in the target's file system, and a dump left on an ephemeral container disk disappears with the pod.

> [!IMPORTANT]
> **Production scenario: the heap dump that took the service down.** *As the interviewer frames it:* "Memory on one instance of the payment service was creeping up during the evening peak. An engineer ran `jmap -dump:live,format=b,file=/tmp/heap.hprof` on the 24 GB heap. The instance stopped answering for tens of seconds, the load balancer marked it unhealthy, the other instances took its traffic and slowed down, and then the pod was evicted because its disk filled. Nobody got the dump. What happened, and what is the procedure?"
> **Reasoning.** `jmap -dump:live` (like `jcmd GC.heap_dump` without `-all`) first runs a full collection and then writes every live object, all inside one safepoint operation, so every request thread waits for the whole time; the time grows with the live heap [Src: HotSpot jdk-25-ga, attachListener.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/services/attachListener.cpp) [Lab: HeapWalkCostTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s05/HeapWalkCostTest.java). The evidence is in the target's own logs: a `Pause Full (Heap Dump Initiated GC)` line and a `HeapDumper` safepoint line whose "At safepoint" time matches the outage, if `-Xlog:safepoint` was on; and a partial `.hprof` in `/tmp`, on the container's writable layer, the size of the live data written before the eviction. The procedure: take the instance out of rotation first (the dump is only evidence if the process survives it); start with the cheap evidence (`VM.flags`, `jstat -gcutil` for the post-collection trend, two `GC.class_histogram`s minutes apart, which show what grows at a fraction of a dump's cost); dump only on the drained instance, to a mounted volume sized for the live heap (`GC.heap_info` shows the used heap), compressed with `-gz=1` [Doc: jcmd man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html); then copy it off the host. Prevention: `-XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=<volume>` in the launch command so the dump happens when the process is dying anyway ([Q10.19](#q10-19)), and a runbook that names the drain step. This differs from [Q10.22](#q10-22), which is the leak hunt itself, and from [Q10.19](#q10-19), which is the standing policy.

> [!NOTE]
> **Version notes.** Java 6: the Attach API, which every tool here except `jps` and `jstat` uses, was introduced [Doc: JEP 451](https://openjdk.org/jeps/451). Java 7: `jcmd` appears in the JDK 7 tools reference [Doc: JDK 7 jcmd page](https://docs.oracle.com/javase/7/docs/technotes/tools/solaris/jcmd.html). Java 8 → 9: the JDK 9 tools reference documents `jhsdb` [Doc: JDK 9 jhsdb page](https://docs.oracle.com/javase/9/tools/jhsdb.htm), and JDK 9 prevents a JVM from attaching to itself by default (`jdk.attach.allowAttachSelf`) [Doc: JEP 451](https://openjdk.org/jeps/451). Java 21: loading a Java or JVM TI agent into a running JVM through the Attach API (for example `jcmd <pid> JVMTI.agent_load`) prints a warning unless the JVM was started with `-XX:+EnableDynamicAgentLoading` [Final since Java 21, JEP 451]; `jcmd` and `jconsole` themselves "will continue to work without command line options and without warnings" [Doc: JEP 451](https://openjdk.org/jeps/451). Java 25 (default): `jstack`, `jmap`, `jinfo`, `jstat`, `jps` and `jhsdb` are each marked "experimental and unsupported" in their man pages (the `jhsdb` `debugd` subcommand and `--connect` options deprecated) [Doc: jstack man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jstack.html) [Doc: jhsdb man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jhsdb.html); `jcmd` carries no such note [Doc: jcmd man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html).

### Best practices and anti-patterns

- Do use `jcmd` for everything it covers, because the JDK's own Troubleshooting Guide recommends it over `jstack`, `jmap` and `jinfo`, and those tools' man pages call them "experimental and unsupported" [Doc: JDK 25 Troubleshooting Guide, Diagnostic Tools](https://docs.oracle.com/en/java/javase/25/troubleshoot/diagnostic-tools.html) [Doc: jmap man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jmap.html).
- Do run the tools inside the target's container, as the target's user, from the target's JDK, because attach checks the user and uses the target's `/tmp`, and tools are not supported across JDK versions [Src: HotSpot jdk-25-ga, attachListener_posix.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/os/posix/attachListener_posix.cpp) [Doc: java man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html).
- Do collect the cheap evidence first (`VM.flags`, `VM.uptime`, `jstat -gcutil`, three thread dumps a few seconds apart), and the heap walks last, because the first group does not stop the application and the second group does [Lab: HeapWalkCostTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s05/HeapWalkCostTest.java) [Src: HotSpot jdk-25-ga, diagnosticCommand.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/services/diagnosticCommand.cpp).
- Do say `-all` or not deliberately on `GC.class_histogram` and `GC.heap_dump`, because the default forces a full collection (the live set, more expensive) and `-all` does not (cheaper, but dead objects are counted); `jmap -histo` has the opposite default [Lab: HeapWalkCostTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s05/HeapWalkCostTest.java) [Src: JDK 25, JMap.java](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.jcmd/share/classes/sun/tools/jmap/JMap.java).
- Do write tool output to timestamped files and keep them with the incident, because thread dumps and histograms are only useful compared with one another (over seconds for threads, minutes for histograms) ([§7](#7-thread-dumps-states-deadlocks-and-contention), [Q10.22](#q10-22)).
- Do take heap dumps on a drained instance, to a mounted volume, with `-gz=1`, because the dump stops the application and its file scales with the live heap [Doc: jcmd man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html) [Lab: HeapWalkCostTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s05/HeapWalkCostTest.java).
- Do read numbers for dashboards and alerts from MXBeans through a metrics library, never by parsing `jstat` output, because the man page says its format may change and MXBeans are a supported API [Doc: jstat man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jstat.html) [Doc: Java 25 API, HotSpotDiagnosticMXBean](https://docs.oracle.com/en/java/javase/25/docs/api/jdk.management/com/sun/management/HotSpotDiagnosticMXBean.html).
- **Security:** treat shell access to a production JVM's container as access to everything in its heap, because whoever can attach as that user can dump the heap (passwords, tokens and personal data in strings and byte arrays), change manageable flags, and load an agent that rewrites code; restrict `exec` into production pods, log its use, and store heap dumps like the production data they contain ([§8](#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)) [Src: HotSpot jdk-25-ga, attachListener.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/services/attachListener.cpp) [Doc: JEP 451](https://openjdk.org/jeps/451).
- **Security:** never start remote JMX with `com.sun.management.jmxremote.authenticate=false` and `ssl=false` outside a laptop, because an unauthenticated JMX port gives the same powers over the network; the defaults (password authentication over TLS) are there for that reason, and the guide recommends client certificates for production [Doc: Monitoring and Management Guide 25, JMX](https://docs.oracle.com/en/java/javase/25/management/monitoring-and-management-using-jmx-technology.html).
- **Security:** leave `-XX:+EnableDynamicAgentLoading` off unless a tool you run needs it, because since Java 21 the warning is how you notice a library loading an agent into your service, and a future release disallows it by default [Doc: JEP 451](https://openjdk.org/jeps/451).
- Do not disable the attach mechanism or performance data on production JVMs to "harden" them without an alternative, because it removes `jcmd` and `jstat` exactly when they are needed; restrict who can reach the container instead [Lab: AttachMechanismTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s05/AttachMechanismTest.java).

### Misconceptions and traps

- *"`jstack` and `jmap` are the modern tools."* They are the older single-purpose clients of the same attach mechanism; `jcmd` sends the same requests and more, the Troubleshooting Guide recommends it, and the old tools' man pages mark them "experimental and unsupported" and possibly unavailable "in future releases" [Doc: JDK 25 Troubleshooting Guide, Diagnostic Tools](https://docs.oracle.com/en/java/javase/25/troubleshoot/diagnostic-tools.html) [Doc: jstack man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jstack.html). The myth persists because years of blog posts and runbooks predate `jcmd` (JDK 7) and nobody rewrote them.
- *"A class histogram is free; only heap dumps are expensive."* `GC.class_histogram` runs a full collection and walks the whole heap at a safepoint; the man page rates its impact "High", the same as a heap dump [Lab: HeapWalkCostTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s05/HeapWalkCostTest.java) [Doc: jcmd man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html). It is cheaper than a dump because it writes a few kilobytes instead of the heap, not because it avoids the pause. The myth comes from small development heaps, where the pause is a few milliseconds.
- *"You need JMX enabled to use `jcmd`."* `jcmd`, `jstack`, `jmap` and `jinfo` use the attach mechanism, a local Unix-domain socket that is on by default and needs no JMX port; `jps` and `jstat` use neither, only the performance-data file [Src: HotSpot jdk-25-ga, attachListener_posix.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/os/posix/attachListener_posix.cpp) [Lab: AttachMechanismTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s05/AttachMechanismTest.java). The confusion comes from `jconsole`, which does use JMX: for a local JVM it attaches and starts the JVM's local management agent first [Src: JDK 25, LocalVirtualMachine.java](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.jconsole/share/classes/sun/tools/jconsole/LocalVirtualMachine.java), so "the tools" and "JMX" look like one thing.
- *"If `jps` does not list it, it is not a Java process (or it is hung)."* `jps` lists only JVMs whose performance-data file it can read; `-XX:-UsePerfData`, a private `/tmp` or another container hides a healthy JVM from it, while `jcmd <pid>` still works [Lab: AttachMechanismTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s05/AttachMechanismTest.java) [Doc: jps man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jps.html). The belief comes from `jps` looking like a Java-only `ps`; it is a reader of one specific file.
- *"`jinfo` / `VM.set_flag` can fix a running JVM's heap size or collector."* Only flags declared manageable are writable at run time; `MaxHeapSize` is refused with `only 'writeable' flags can be set`, and `HotSpotDiagnosticMXBean.setVMOption` throws `IllegalArgumentException` [Lab: JcmdCommandsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s05/JcmdCommandsTest.java) [Lab: DiagnosticMXBeanTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s05/DiagnosticMXBeanTest.java). Heap layout and collector are fixed when the JVM starts ([09 §8](09-jvm-garbage-collection.md#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)). The myth comes from `jinfo`'s name and from the handful of logging-style flags that really are manageable.
- *"`kill -3` kills the JVM."* `SIGQUIT` makes HotSpot print a thread dump (with deadlock detection and a heap summary) to its standard output and keep running; it is also the signal the attach handshake uses [Src: HotSpot jdk-25-ga, os.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/os.cpp). The fear comes from `kill`'s name and from processes that do not handle `SIGQUIT`, for which the default action terminates them; for that reason the Linux attach code checks that the target catches `SIGQUIT` before sending it [Src: JDK 25, VirtualMachineImpl.java (Linux)](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.attach/linux/classes/sun/tools/attach/VirtualMachineImpl.java).

Questions that drill this section: [Q10.12](#q10-12), [Q10.19](#q10-19), [Q10.22](#q10-22).

## 6. Profiling with JDK Flight Recorder and Mission Control
### The problem it solves

A release goes out on Tuesday, and by Wednesday the checkout service runs at 80% CPU where it used to run at 35%, with p99 latency doubled. The dashboards say "busy" and the logs say nothing unusual; neither says *which code* is burning the CPU, which allocations are new, or which lock threads now wait on. The tools of [§5](#5-the-diagnostic-command-line-tools-jcmd-jstack-jmap-jstat-and-jinfo) give snapshots: a thread dump shows where threads are at one instant, a histogram what fills the heap at one instant. Three thread dumps cannot tell a method that takes 40% of the CPU from one that happened to be on the stack. What the team needs is a record of the last few minutes, with enough samples to be statistically right, taken on the production instance under real load, at a cost low enough to leave running before anyone knows there will be an incident.

That is what JDK Flight Recorder (JFR) is for: "a low-overhead data collection framework for troubleshooting Java applications and the HotSpot JVM", built into the JDK since 11 [Doc: JEP 328](https://openjdk.org/jeps/328). It answers "where is the time going?" (CPU sampling), "who allocates?" (allocation sampling), "who waits on what?" (lock and park events), and "what was the JVM doing meanwhile?" (GC, safepoint, compilation and deoptimization events) from one file.

### Mental model

Think of an aircraft's flight data recorder, which is where the name comes from. Every system on board writes short, typed entries (engine temperature every second, every control input as it happens) into a buffer that keeps the last stretch of flight and overwrites the oldest data. Nobody reads it during a normal flight; after an incident, investigators pull the recorder and reconstruct the minutes before it. JFR works the same way: the JVM, the JDK libraries and your own code write typed *events* (a garbage collection, a lock wait longer than 20 ms, a stack sample every 20 ms, a checkout that took 300 ms), most of them into a rolling buffer, and when something goes wrong you *dump* the last N minutes into a file and analyse it offline.

Two kinds of entries matter for profiling. Some are **recorded when something happens** (a collection, a contended lock acquired after a wait, a class loaded): they carry a start time, often a duration, and the stack where they happened. Others are **samples**: every 20 ms, JFR looks at a few running threads and records the stack each one is executing. One sample says almost nothing; a thousand samples, counted by method, say where the CPU time goes. That is *statistical profiling*: the method that appears in 60% of the samples is using about 60% of the sampled time.

How an event travels from the thread that produces it to the tool that reads it:

```mermaid
flowchart LR
    T1[application thread] --> L1[thread-local buffer]
    T2[JVM thread: GC, JIT] --> L2[thread-local buffer]
    L1 -- full or flushed --> G[global in-memory buffers]
    L2 -- full or flushed --> G
    G -- written every second --> R[(disk repository: chunk files)]
    R -- maxage / maxsize drop oldest chunks --> R
    R -- JFR.dump, stop or exit --> F[recording file .jfr]
    R -- RecordingStream / EventStream --> S[in-process or out-of-process consumer]
    F --> V[jfr print / view / summary]
    F --> J[JDK Mission Control]
    F --> C[jdk.jfr.consumer RecordingFile]
```

What to notice: a thread writes to its own buffer without a lock, so recording an event costs the producer very little; the disk repository is what makes a long rolling history affordable, and its size and age limits are what make "the last 30 minutes" a setting rather than a growing file; and the same data is read three ways (a file after the fact, a live stream, or a dump of the rolling history at incident time) [Doc: JEP 328](https://openjdk.org/jeps/328) [Doc: JEP 349](https://openjdk.org/jeps/349) [Doc: java man page, `-XX:StartFlightRecording`](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html).

A profile is read as a *flame graph* more often than as a table. A sketch (not real output) of what one shows for the service above:

```text
 [ PricingWork.quote ··························· ][ labels ········· ]
 [ Checkout.place ················································ ][ Json.write ··· ]
 [ OrderController.post ······························································ ]
 [ Thread.run ········································································ ]
```

What to notice: the width of a frame is the share of samples in which it was on the stack, never time order (the horizontal axis "does not preserve information on when a particular stack trace was taken" [Doc: async-profiler, FlameGraph interpretation](https://github.com/async-profiler/async-profiler/blob/master/docs/FlamegraphInterpretation.md)); height is call depth; the frames that matter are wide frames with little above them, because that is where the samples ended, that is, where the CPU actually was.

### How it actually works

**What JFR records.** JDK 11 moved Flight Recorder, "previously a commercial feature of the Oracle JDK", into OpenJDK with an API to produce and consume events (`jdk.jfr`, which needs only `java.base`), a binary file format, and events for the operating system, the JVM and the JDK libraries [Doc: JEP 328](https://openjdk.org/jeps/328). The HotSpot JVM alone "emits more than 500 data points" through it [Doc: JEP 349](https://openjdk.org/jeps/349). `jfr metadata` prints every event type with its fields; `jfr summary <file>` counts the events of a recording by type and size [Doc: jfr man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jfr.html). Each event type has *settings*: `enabled`, `threshold` (record only if the duration is at least this), `stackTrace` (record the stack where the event was committed), `period` (for periodic events), and for some events `throttle` (at most N events per second) [Doc: JEP 328](https://openjdk.org/jeps/328) [Doc: Java 25 API, jdk.jfr](https://docs.oracle.com/en/java/javase/25/docs/api/jdk.jfr/jdk/jfr/package-summary.html).

**Two settings files.** The JDK ships two sets of settings in `$JAVA_HOME/lib/jfr`. `default.jfc` is labelled "Low overhead configuration safe for continuous use in production environments, typically less than 1 % overhead"; `profile.jfc` "Low overhead configuration for profiling, typically around 2 % overhead" [Src: JDK 25, default.jfc](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.jfr/share/conf/jfr/default.jfc) [Src: JDK 25, profile.jfc](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.jfr/share/conf/jfr/profile.jfc). The man pages say the same in words: `default.jfc` "can be used with recordings that run continuously", `profile.jfc` is for "short periods of time when more information is needed" [Doc: java man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html). These percentages are the JDK's own statements about typical cases, not a guarantee for your workload. The events that answer the common questions, with their settings in the two files of JDK 25:

| Question | Event | `default.jfc` | `profile.jfc` |
|---|---|---|---|
| Where does CPU time go (Java code)? | `jdk.ExecutionSample` | every 20 ms | every 10 ms |
| Where do threads sit in native code? | `jdk.NativeMethodSample` | every 20 ms | every 20 ms |
| Who allocates? | `jdk.ObjectAllocationSample` | at most 150/s | at most 300/s |
| Who waits for a `synchronized` monitor? | `jdk.JavaMonitorEnter` | waits ≥ 20 ms | waits ≥ 10 ms |
| Who parks (`java.util.concurrent` locks, queues)? | `jdk.ThreadPark` | parks ≥ 20 ms | parks ≥ 10 ms |
| What did the collector do? | `jdk.GarbageCollection` | every collection | every collection |
| How long were safepoints? | `jdk.SafepointBegin` | ≥ 10 ms | every one |
| What did the JIT undo? | `jdk.Deoptimization` | yes, no stack | yes, with stack |
| What might be leaking? | `jdk.OldObjectSample` | yes, no allocation stack | yes, with allocation stack |
| What are all threads doing? | `jdk.ThreadDump` | once per chunk | every 60 s |
| CPU time per thread, exactly sampled (Linux) | `jdk.CPUTimeSample` [Experimental in Java 25: jdk.CPUTimeSample event, Linux only, no unlock flag, JEP 509] [Doc: JEP 509](https://openjdk.org/jeps/509) | off | off (10 ms when enabled) |
| How often and how long is this method called? | `jdk.MethodTiming`, `jdk.MethodTrace` [Final since Java 25, JEP 520] [Doc: JEP 520](https://openjdk.org/jeps/520) | on, with an empty filter | on, with an empty filter |

Rows: [Src: JDK 25, default.jfc](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.jfr/share/conf/jfr/default.jfc) [Src: JDK 25, profile.jfc](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.jfr/share/conf/jfr/profile.jfc) (read from the installed JDK 25.0.5.1 on 2026-12-12). The two last rows are the Java 25 additions explained below; an empty filter instruments nothing, so those two events cost nothing until a filter names a method.

**Starting a recording.** Three routes reach the same recorder. At launch, `-XX:StartFlightRecording:<options>` is "equivalent to the `JFR.start` diagnostic command" [Doc: java man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html). On a running JVM, `jcmd <pid> JFR.start`, `JFR.dump`, `JFR.stop`, `JFR.check` and `JFR.view` use the attach mechanism of [§5](#5-the-diagnostic-command-line-tools-jcmd-jstack-jmap-jstat-and-jinfo); the man page rates `JFR.start`, `JFR.dump` and `JFR.stop` "Impact: Low" and `JFR.view` "Medium" [Doc: jcmd man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html). In code, `jdk.jfr.Recording` starts one in-process, and the `FlightRecorderMXBean` does the same over JMX, which is how JDK Mission Control controls a remote JVM [Doc: Java 25 API, jdk.jfr](https://docs.oracle.com/en/java/javase/25/docs/api/jdk.jfr/jdk/jfr/package-summary.html). The options that matter (JDK 25 names):
- `settings=default|profile|<file.jfc>` (default `default.jfc`), and single settings as `<event>#<setting>=<value>`, for example `jdk.JavaMonitorEnter#threshold=5ms`;
- `duration=` (0, unlimited, by default) for a *time-fixed* recording, or `maxage=`/`maxsize=` (both unlimited by default) for a *continuous* one: the disk repository keeps chunk files and drops the oldest when either limit is reached;
- `filename=` (written when the recording stops, `%p` and `%t` expand to the PID and a timestamp), `dumponexit=` (off by default), `name=` (to address the recording from `jcmd`);
- `disk=` (on by default): without the repository, the history is only what fits in the in-memory buffers (`memorysize`, 10 MB by default, in `-XX:FlightRecorderOptions`);
- `path-to-gc-roots=` (off by default) collects the reference chain of old-object samples at the end, "time-consuming", for leak hunting ([§8](#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)).

All from [Doc: java man page, `-XX:StartFlightRecording` and `-XX:FlightRecorderOptions`](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html) [Doc: jcmd man page, JFR.start](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html). `JFR.dump` writes the data so far and "the recording continues to run after the data is written"; with `maxage=` or `begin=`/`end=` it dumps only a time window, for example `maxage=15m` for the quarter-hour around the incident [Doc: jcmd man page, JFR.dump](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html). In the lab, a JVM started with `-XX:StartFlightRecording=name=continuous,maxage=30m,maxsize=100m` printed `Started recording 1.`, `JFR.check` reported `name=continuous maxsize=100.0MB maxage=30m (running)`, and after `JFR.dump` the recording was still running and the file held the JVM's events; on a JVM started without JFR, `JFR.start name=incident` and `JFR.dump name=incident filename=…` produced a file that `jfr summary` read [Lab: JfrCommandsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s06/JfrCommandsTest.java).

**The buffers and the repository.** "Threads write events, lock-free, to thread-local buffers. Once a thread-local buffer fills up, it is promoted to a global in-memory circular buffer system which maintains the most recent event data. Depending on configuration, the oldest data is either discarded or written to disk" [Doc: JEP 328](https://openjdk.org/jeps/328). The thread-local buffer is 8 KB by default, the disk *repository* is a directory in the system's temporary directory unless `repository=` says otherwise, and chunk files are at most 12 MB [Doc: java man page, `-XX:FlightRecorderOptions`](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html). Since JDK 14 the JVM flushes the thread-local buffers to the repository "once every second", and a `RecordingStream` (in-process) or `EventStream.openRepository(path)` (another process, reading the repository's files) delivers events to handlers after each flush, without dumping a file; this is *event streaming* [Doc: JEP 349](https://openjdk.org/jeps/349). A custom event that is not enabled in any running recording costs one check: `isEnabled()` is false, `shouldCommit()` is false, and nothing is written [Doc: Java 25 API, Event](https://docs.oracle.com/en/java/javase/25/docs/api/jdk.jfr/jdk/jfr/Event.html); the lab asserts it [Lab: CustomEventTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s06/CustomEventTest.java).

**Reading a recording.** `jfr print [--events <names>] [--stack-depth <n>] <file>` prints events as text (stacks cut to 5 frames by default), or as `--json`/`--xml`; `jfr view <view> <file>` aggregates events into tables such as `hot-methods`, `allocation-by-site`, `contention-by-site`, `gc-pauses`, `safepoints` or `exception-by-site`; `jfr scrub` removes events from a file; `jfr summary` counts them [Doc: jfr man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jfr.html). The same views run against a live JVM with `jcmd <pid> JFR.view <view>`, over the last 10 minutes by default [Doc: jcmd man page, JFR.view](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html). In code, `RecordingFile.readAllEvents(path)` returns `RecordedEvent`s whose fields are read by name [Doc: Java 25 API, jdk.jfr.consumer](https://docs.oracle.com/en/java/javase/25/docs/api/jdk.jfr/jdk/jfr/consumer/package-summary.html); every lab test of this section reads its file that way. JDK Mission Control (JMC) is the graphical client (flame graphs, automated analysis, a JMX console); it "is not part of the regular JDK installation" and is developed and downloaded separately [Doc: JDK 25 Troubleshooting Guide, Diagnostic Tools](https://docs.oracle.com/en/java/javase/25/troubleshoot/diagnostic-tools.html) [Doc: OpenJDK JMC project](https://openjdk.org/projects/jmc/); the JDK 25.0.5.1 used for the lab has `bin/jfr` and no `jmc` (checked 2026-12-12).

**CPU profiling: execution samples, and the safepoint-bias problem.** `jdk.ExecutionSample` is a "Snapshot of a thread executing Java code. Threads that are not executing Java code, including those waiting or executing native code, are not included"; `jdk.NativeMethodSample` covers threads in native code [Src: JDK 25, `jfr metadata`](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jfr.html). The sampler is statistical: at each interval it picks a subset of running threads, and a failed attempt is not reported [Doc: JEP 509](https://openjdk.org/jeps/509). In the lab, a recording with only execution samples at 10 ms, around 800 ms of a thread running `PricingWork.quote`, held at least 10 samples of that thread with `quote` as the top frame in most of them, and `jfr view hot-methods` listed `PricingWork.quote(long)` [Lab: SamplingProfileTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s06/SamplingProfileTest.java).

*How* a sampler gets a stack matters. HotSpot can walk a thread's stack reliably only "at well-defined code locations known as safepoints" (the points where threads can be paused for the VM, [09 §9](09-jvm-garbage-collection.md#9-safepoints-and-time-to-safepoint)); a profiler that samples only there suffers *safepoint bias*: "a frequently-executed span of code might not be anywhere near a safepoint", so its samples land on the nearest poll instead of on the code that used the time [Doc: JEP 518](https://openjdk.org/jeps/518). A sampler written in Java on top of `Thread.getAllStackTraces()` has exactly that problem: the call reaches `ThreadService::dump_stack_traces`, which runs the VM operation `VM_ThreadDump` [Src: HotSpot jdk-25-ga, jvm.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/prims/jvm.cpp) [Src: HotSpot jdk-25-ga, threadService.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/services/threadService.cpp), and in the lab each call left one `Safepoint "ThreadDump"` line in the child's `-Xlog:safepoint` output [Lab: SafepointBiasTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s06/SafepointBiasTest.java). Before Java 25, JFR avoided the bias by suspending a thread anywhere and parsing its stack with heuristics, which were "inefficient" and, when wrong, "can crash the JVM". **JEP 518 (Java 25) samples cooperatively** [Changed in Java 25: JFR's sampler walks stacks cooperatively, JEP 518]: the sampler thread suspends the target only long enough to record its program counter and stack pointer in a request, the target runs on to its next safepoint poll, and there it walks its own stack, "adjusting for safepoint bias", and emits the sample. The JEP lists what remains biased (samples inside a method with an intrinsic implementation are attributed to the last Java frame) and keeps the old approach for threads in native code [Doc: JEP 518](https://openjdk.org/jeps/518).

**CPU-time sampling** [Experimental in Java 25: jdk.CPUTimeSample event, Linux only, no unlock flag, JEP 509]. Execution samples are taken at intervals of *wall-clock* time among running threads. JEP 509 adds `jdk.CPUTimeSample`, driven by the Linux kernel's CPU-time timer, which samples "every thread running Java code at fixed intervals of CPU time" and counts native code against the Java method that called it; it is off in both settings files (`throttle` 500/s when enabled by default, 10 ms in `profile.jfc`), and `jdk.CPUTimeSamplesLost` reports dropped samples. It is enabled per recording, for example `jcmd <pid> JFR.start settings=<file with jdk.CPUTimeSample#enabled=true> duration=4m` [Doc: JEP 509](https://openjdk.org/jeps/509). As an experimental feature it gets this paragraph only.

**Allocation profiling.** `jdk.ObjectAllocationSample` records a sample of allocations, throttled to a rate, with the allocated class, the allocating thread and stack, and a `weight`: "Aggregating the weights for a large number of samples, for a particular class, thread or stack trace, gives a statistically accurate representation of the allocation pressure" [Src: JDK 25, `jfr metadata`](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jfr.html). It answers "who allocates the bytes behind this GC rate?" ([09 §8](09-jvm-garbage-collection.md#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)), the question a heap dump cannot answer because a dump shows what is *alive*, not what was allocated and died. In the lab, samples taken on the thread running `PricingWork.labels` named `labels` as the top frame, `byte[]` (`[B`) as the class and a positive weight [Lab: SamplingProfileTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s06/SamplingProfileTest.java). Exception cost (the stack trace `fillInStackTrace` captures, [06 §4](06-java-exceptions-strings-io.md#4-custom-exceptions-the-cost-of-stack-traces-and-the-jvms-errors)) has its own events: `jdk.JavaExceptionThrow` is on in both files, throttled to 100/s in `default.jfc` [Src: JDK 25, default.jfc](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.jfr/share/conf/jfr/default.jfc); `jfr view exception-by-site` ranks the throwing sites [Doc: jfr man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jfr.html).

**Contention.** `jdk.JavaMonitorEnter` is written when a thread finally enters a `synchronized` monitor it had to wait for, if the wait is at least the threshold; it names the monitor's class, the previous owner and the waiting thread's stack. `jdk.ThreadPark` does the same for `LockSupport.park`, which is what `ReentrantLock`, `CountDownLatch` and blocking queues use ([12 § 2](12-concurrency-locks-atomics-collections.md#2-condition-locksupport-and-the-abstractqueuedsynchronizer)). In the lab, with the threshold at 0 ms, one forced wait on a `StockLedger` monitor produced exactly one event naming `StockLedger`, the waiting thread `ledger-reader` and the previous owner `ledger-writer` [Lab: ContentionEventTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s06/ContentionEventTest.java). Where a thread dump ([§7](#7-thread-dumps-states-deadlocks-and-contention)) shows who is blocked *now*, these events show the total time lost per lock over the recording (`jfr view contention-by-site`).

**Custom events.** Application code defines events by extending `jdk.jfr.Event`: fields of primitive types, `String`, `Thread` or `Class` are recorded, other types are "silently ignored"; `begin()`/`end()` time the work, `commit()` writes it, and `shouldCommit()` tells whether a commit would be kept (an enabled event whose duration is within the threshold), so expensive fields are filled only then. Annotations give the name, label, category and defaults such as `@Threshold` [Doc: Java 25 API, Event](https://docs.oracle.com/en/java/javase/25/docs/api/jdk.jfr/jdk/jfr/Event.html) [Doc: Java 25 API, jdk.jfr](https://docs.oracle.com/en/java/javase/25/docs/api/jdk.jfr/jdk/jfr/package-summary.html). A business event in the same file as the JVM's events lets you line up "this checkout took 900 ms" with the collection, lock wait or deoptimization of the same seconds. In the lab, the event's fields came back from the file, and an `@Threshold("20 ms")` on the class kept fast checkouts out of a recording that did not configure the event [Lab: CustomEventTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s06/CustomEventTest.java). Metrics for dashboards are a separate pipeline (Micrometer, OpenTelemetry), [44](44-observability-logging-metrics-slos.md)'s subject.

> **Framework vs language.** Here, the JDK vs libraries. JFR is part of the JDK, "a low-overhead data collection framework for troubleshooting Java applications and the HotSpot JVM" [Doc: JEP 328](https://openjdk.org/jeps/328): the recorder runs inside HotSpot and the API is the JDK's own `jdk.jfr` module, so it needs no dependency [Doc: Java 25 API, jdk.jfr](https://docs.oracle.com/en/java/javase/25/docs/api/jdk.jfr/jdk/jfr/package-summary.html). Micrometer and OpenTelemetry are libraries the application adds. Micrometer is "an application metrics facade for the most popular monitoring tools" [Src: Micrometer 1.17.2, README.md](https://github.com/micrometer-metrics/micrometer/blob/v1.17.2/README.md); the OpenTelemetry Java project is an API "for recording telemetry" and an SDK "for managing telemetry recorded by the API" [Src: OpenTelemetry Java 1.62.0, README.md](https://github.com/open-telemetry/opentelemetry-java/blob/v1.62.0/README.md). A recording answers what one JVM did in given seconds; the libraries feed the dashboards and traces that [44](44-observability-logging-metrics-slos.md) covers.

**Method timing and tracing (Java 25).** Sampling cannot say how many times a method ran or how long each call took. JEP 520 adds two events, `jdk.MethodTiming` (invocation count and minimum, average and maximum time) and `jdk.MethodTrace` (one event with a stack per call, above a threshold), selected by a filter such as `com.example.Foo::bar`, a class, an annotation (`@jakarta.ws.rs.GET`) or `::<clinit>`; the JVM instruments the matching methods "by injecting bytecode" while a recording asks for them and removes it afterwards, so no source change is needed. Both settings files expose them as the `method-timing` and `method-trace` options (`-XX:StartFlightRecording:method-timing=::<clinit>`, `jcmd <pid> JFR.start method-trace=…`), and `jfr view method-timing` prints the table [Doc: JEP 520](https://openjdk.org/jeps/520). The JEP states the trade: it "is not a goal to time or trace a large number of methods simultaneously", and timing gives up JFR's usual "less than one percent" CPU target [Doc: JEP 520](https://openjdk.org/jeps/520). In the lab, a recording filtering `PricingWork::quote` counted exactly 1,234 invocations for 1,234 calls and wrote 1,234 trace events [Lab: MethodTimingTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s06/MethodTimingTest.java).

**Sampling vs instrumenting profilers, and async-profiler.** A *sampling* profiler looks at stacks at intervals: its overhead depends on the sampling rate, not on how often your methods run, and its numbers are statistical. An *instrumenting* profiler adds code to methods: its counts are exact and its overhead grows with the number of calls instrumented, which is why JEP 520 limits itself to a few methods [Doc: JEP 520](https://openjdk.org/jeps/520) [Doc: JEP 518](https://openjdk.org/jeps/518). async-profiler is a widely used third-party sampling profiler for HotSpot that, by its own description, "does not suffer from the Safepoint bias problem", uses a "HotSpot-specific API to collect stack traces", and also monitors non-Java threads such as GC and JIT compiler threads and shows native and kernel frames [Doc: async-profiler README](https://github.com/async-profiler/async-profiler/blob/master/README.md); the JDK's own JEPs note that such tools reach the runtime "through unsupported internal interfaces" (`AsyncGetCallTrace`, Linux's CPU timer) [Doc: JEP 509](https://openjdk.org/jeps/509) [Doc: JEP 518](https://openjdk.org/jeps/518). It is a pointer here: every lab result in this module comes from JDK tools.

### Code

The approach: record in the test JVM with `jdk.jfr.Recording`, enabling only the events the test asks about, run a workload whose profile is known on a named thread, dump the file, and read it back with `RecordingFile`; for the operational route, point `jcmd JFR.*` at a running child and read its file with the `jfr` tool.

1. Define a business event and wrap one unit of work in it (`CheckoutEvent`, `Checkout.place`).
2. Start a `Recording` with explicit settings (`<event>#<setting>` names), run the work on a named platform thread, stop and dump to a `@TempDir`.
3. Read the events by name and assert what is structural (the field values, the thread, the top frame, the monitor class), never a sample count or a percentage, because samples are statistical.
4. For a running JVM, use `m10.support.RunningJvm` and `JdkTool` from [§5](#5-the-diagnostic-command-line-tools-jcmd-jstack-jmap-jstat-and-jinfo): `JFR.start`, `JFR.check`, `JFR.dump`, then `jfr summary` or `RecordingFile` on the file.

A business event and the code that commits it:

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m10/s06/CheckoutEvent.java
@Name("dev.interview.Checkout")
@Label("Checkout")
@Category("Orders")
@Description("One order placed through the checkout")
@Threshold("20 ms")
public class CheckoutEvent extends Event {

    @Label("Order id")
    String orderId;

    @Label("Items")
    int items;
}
```

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m10/s06/Checkout.java
    public static long place(String orderId, int items) {
        var event = new CheckoutEvent();
        event.begin();
        long total = PricingWork.quote(items * 1_000L);
        event.end();
        if (event.shouldCommit()) {
            event.orderId = orderId;
            event.items = items;
            event.commit();
        }
        return total;
    }
```

Recording it in-process and reading it back:

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m10/s06/CustomEventTest.java
    void recordsACustomEventWithItsFields(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("checkout.jfr");
        try (var recording = new Recording()) {
            recording.enable(CheckoutEvent.class).withThreshold(Duration.ZERO);
            recording.start();

            Checkout.place("A-17", 3);

            recording.stop();
            recording.dump(file);
        }

        var checkouts = RecordedEvents.named(file, "dev.interview.Checkout");
        assertThat(checkouts).hasSize(1);
        RecordedEvent checkout = checkouts.getFirst();
        assertThat(checkout.getString("orderId")).isEqualTo("A-17");
        assertThat(checkout.getInt("items")).isEqualTo(3);
        assertThat(checkout.getDuration()).isPositive();
        assertThat(RecordedEvents.topMethod(checkout)).isEqualTo("Checkout.place");
    }
```

A CPU profile asserted as an invariant: the busy thread's samples mostly end in the busy method:

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m10/s06/SamplingProfileTest.java
    private static final Map<String, String> EXECUTION_SAMPLES =
            Map.of("jdk.ExecutionSample#enabled", "true", "jdk.ExecutionSample#period", "10 ms");

    void executionSamplesNameTheBusyMethod(@TempDir Path dir) throws Exception {
        Path file = recordWhileRunning(dir, EXECUTION_SAMPLES, "pricing-worker", SamplingProfileTest::computeQuotes);

        var samples = RecordedEvents.named(file, "jdk.ExecutionSample").stream()
                .filter(sample ->
                        RecordedEvents.threadName(sample, "sampledThread").equals("pricing-worker"))
                .toList();
        long onQuote = samples.stream()
                .filter(sample -> RecordedEvents.topMethod(sample).equals("PricingWork.quote"))
                .count();
        assertThat(samples).hasSizeGreaterThanOrEqualTo(10);
        assertThat(onQuote).isGreaterThan(samples.size() / 2);
    }
```

What the tools print for a 2-second run of a thread named `pricing-worker` that loops over `PricingWork.quote`, `PricingWork.labels` and `Checkout.place`, recorded with `-XX:StartFlightRecording:filename=shift.jfr,settings=profile` (manual run, 2026-12-12; percentages vary run to run):

```text
$ jfr view hot-methods shift.jfr
                       Java Methods that Execute the Most

Method                                                          Samples Percent
--------------------------------------------------------------- ------- -------
dev.interview.jvm.m10.s06.PricingWork.quote(long)                   104  60.12%
dev.interview.jvm.m10.s06.PricingWork.labels(int)                    68  39.31%
dev.interview.jvm.m10.s06.Checkout.place(String, int)                 1   0.58%

$ jfr view allocation-by-site shift.jfr
                               Allocation by Site

Method                                                      Allocation Pressure
----------------------------------------------------------- -------------------
dev.interview.jvm.m10.s06.PricingWork.labels(int)                        99.58%
java.util.concurrent.ConcurrentHashMap.initTable()                        0.41%
(rows cut)
```

```text
$ jfr print --events ExecutionSample --stack-depth 3 shift.jfr
jdk.ExecutionSample {
  startTime = 11:09:22.005 (2026-12-12)
  sampledThread = "pricing-worker" (javaThreadId = 27)
  state = "STATE_RUNNABLE"
  stackTrace = [
    dev.interview.jvm.m10.s06.Checkout.place(String, int) line: 14
    Shift.lambda$main$0() line: 4
    java.lang.Thread.run() line: 1474
  ]
}
```

What to notice: `hot-methods` counts the *top* frame of each sample, its self time (`jfr view --verbose hot-methods` prints the query, `stackTrace.topFrame`, and `allocation-by-site` sums `weight` by top frame), so `Checkout.place`, which calls `quote` for all of its work, appears with a single sample of its own; the one sample shown above is that one, caught on line 14 of `Checkout` itself. A flame graph of the same file would show `place` as a wide frame with `quote` on top of it.

The operational route: a continuous recording from launch, checked and dumped from outside:

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m10/s06/JfrCommandsTest.java
    void continuousRecordingIsDumpedOnDemand(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("on-demand.jfr");
        List<String> options = List.of("-Xmx64m", "-XX:StartFlightRecording=name=continuous,maxage=30m,maxsize=100m");
        try (var target = RunningJvm.start(DiagnosticTarget.class, options, dir)) {
            var check = JdkTool.jcmd(target.pid(), "JFR.check");
            var dump = JdkTool.jcmd(target.pid(), "JFR.dump", "name=continuous", "filename=" + file);
            var checkAfterDump = JdkTool.jcmd(target.pid(), "JFR.check");

            assertThat(target.output()).anyMatch(line -> line.contains("Started recording 1."));
            assertThat(check.text()).contains("name=continuous maxsize=100.0MB maxage=30m (running)");
            assertThat(dump.exitCode()).isZero();
            assertThat(checkAfterDump.text()).contains("(running)");
        }
        assertThat(Files.size(file)).isPositive();
        assertThat(RecordedEvents.named(file, "jdk.JVMInformation")).isNotEmpty();
    }
```

The same as incident commands. The launch flag belongs in every production start command; the rest is what an operator types (options: [Doc: java man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html) [Doc: jcmd man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html) [Doc: jfr man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jfr.html)):

```bash
# At launch: a rolling history of 30 minutes, at most 250 MB, low-overhead settings
java -XX:StartFlightRecording=name=continuous,settings=default,maxage=30m,maxsize=250m,dumponexit=true,filename=/recordings/%p-%t.jfr -jar orders.jar

# During the incident, as the JVM's user, with the JVM's own JDK (§5)
jcmd <pid> JFR.check                                   # which recordings run, with which limits
jcmd <pid> JFR.view hot-methods                        # quick look without a file (last 10 minutes)
jcmd <pid> JFR.dump name=continuous maxage=15m filename=/recordings/incident-$(date +%s).jfr
jcmd <pid> JFR.start name=deep settings=profile duration=2m filename=/recordings/deep-$(date +%s).jfr

# Offline, on a copy of the file
jfr summary incident.jfr
jfr view hot-methods incident.jfr
jfr view allocation-by-site incident.jfr
jfr view contention-by-site incident.jfr
jfr print --events jdk.GarbageCollection,jdk.SafepointBegin incident.jfr
```

### Failure modes and operations

- **Recording only after the incident.** A recording started when someone notices the problem records the recovery, not the cause. The `default.jfc` overhead statement ("safe for continuous use in production") is what makes a continuous recording with `maxage`/`maxsize` the standing policy, dumped with `JFR.dump` when an alert fires [Src: JDK 25, default.jfc](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.jfr/share/conf/jfr/default.jfc) [Doc: jcmd man page, JFR.dump](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html). The policy that puts it in the launch command, with heap-dump and GC-log flags, is [Q10.19](#q10-19).
- **Overhead under load.** Sampling cost scales with the sampling rate and stack depth (64 frames by default, up to 2,048, and the man page warns that values above 64 "could create significant overhead"), event cost with how many events pass their thresholds [Doc: java man page, `-XX:FlightRecorderOptions`](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html). A `profile` recording left on indefinitely, thresholds lowered to 0 ms on lock events, method tracing on a hot method, or `path-to-gc-roots=true` (which the man page calls "time-consuming" and, for `JFR.dump`, says "can cause the application to pause for a short period") each move the cost from "background" to "measurable" [Doc: jcmd man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html) [Doc: JEP 520](https://openjdk.org/jeps/520). A custom event on a hot path without a threshold floods the recording: in a manual run (2026-12-12), 2 seconds of a loop calling `Checkout.place` with the event's threshold at 0 ms wrote 19,958 checkout events, more than any JVM event type in the same file. Give hot-path events a threshold (`@Threshold`), and check `jfr summary` after enabling a new event.
- **Disk and memory.** Without `maxage`/`maxsize` a continuous recording's repository grows without limit (both default to 0, "no maximum"); with `disk=false` the history is only what fits in `memorysize` (10 MB by default) [Doc: java man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html). The repository lives in the temporary directory by default, which in a container is often a small, ephemeral layer: set `repository=` or `filename=` to a mounted volume, and copy dumps off the instance before it is replaced.
- **A non-representative window.** A profile of a quiet minute, of the first minute after start-up (interpreter and JIT compilation dominate, [§1](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation)) or of an instance that was not the slow one answers a different question. Dump the window around the incident (`JFR.dump maxage=` or `begin=`/`end=`) from the affected instance, and compare with a dump from a healthy one.
- **What execution samples miss.** Threads waiting (on I/O, locks, a pool) are not in `jdk.ExecutionSample` at all, and threads in native code are only in `jdk.NativeMethodSample` [Src: JDK 25, `jfr metadata`](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jfr.html). A latency problem caused by waiting therefore shows up in `JavaMonitorEnter`, `ThreadPark`, socket and file events, not in `hot-methods`: a CPU profile of a slow-but-idle service looks healthy.
- **Configuration, observability and deployment.** Configuration: everything is a launch flag or a `jcmd` option, and `JFR.configure` changes repository and dump paths at run time [Doc: jcmd man page, JFR.configure](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html). Observability: `-Xlog:jfr+startup=warning` shows only JFR's start-up warnings and errors [Doc: java man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html); `jcmd JFR.check` shows what is running. Deployment: a JVM started with `-XX:StartFlightRecording` logs `Started recording 1.` and the `jcmd` command that dumps it [Lab: JfrCommandsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s06/JfrCommandsTest.java), and `dumponexit=true` writes the recording "when the JVM shuts down" [Doc: java man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html); a kill with `SIGKILL` (an OOM kill, [§10](#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)) gives the JVM no shutdown, so no dump is written then: dump when the alert fires, not on the way down.

> [!NOTE]
> **Version notes.** Java 8: Flight Recorder was "a commercial feature of the Oracle JDK" [Doc: JEP 328](https://openjdk.org/jeps/328); the `-XX:+FlightRecorder` switch "has not been required" since JDK 8u40 and is listed under deprecated options in 25 [Doc: java man page, Deprecated Java Options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html). Java 11: JFR in OpenJDK, with `-XX:StartFlightRecording`, `jcmd JFR.*` and the `jdk.jfr` API [Final since Java 11, JEP 328]. Java 14: event streaming (`RecordingStream`, `EventStream`) [Final since Java 14, JEP 349]. Java 16: `jdk.ObjectAllocationSample`, enabled by default at most 150 events/s (`default`) and 300/s (`profile`), while the TLAB allocation events, which have higher overhead, became disabled in both files [Doc: JDK 16 release notes, JDK-8257602](https://www.oracle.com/java/technologies/javase/16-relnote-issues.html). Java 21: `jfr view` and `jcmd JFR.view` [Doc: JDK 21 release notes, JDK-8306703](https://www.oracle.com/java/technologies/javase/21-relnote-issues.html). Java 25 (default): cooperative sampling, an implementation change with no new options [Doc: JEP 518](https://openjdk.org/jeps/518); method timing and tracing [Final since Java 25, JEP 520]; CPU-time sampling on Linux [Experimental in Java 25: jdk.CPUTimeSample event, no unlock flag, JEP 509].

### Best practices and anti-patterns

- Do run every production JVM with a continuous recording (`-XX:StartFlightRecording=settings=default,maxage=…,maxsize=…`), because the JDK states the default settings are "safe for continuous use in production" and the evidence of an incident is in the minutes *before* anyone reacts [Src: JDK 25, default.jfc](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.jfr/share/conf/jfr/default.jfc) [Doc: java man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html).
- Do use `settings=profile` or a lowered threshold for a bounded time (`duration=2m`), because the `profile` file is "for short periods of time" and its stated overhead is about twice the default's [Doc: java man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html) [Src: JDK 25, profile.jfc](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.jfr/share/conf/jfr/profile.jfc).
- Do read a CPU profile by path, not only by top method: open the flame graph or `jfr print --stack-depth`, and ask whether the work under the wide frame is needed at all, because `hot-methods` counts self time only and the fix is often one level down (a call that should be cached) [Doc: jfr man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jfr.html) [Lab: SamplingProfileTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s06/SamplingProfileTest.java).
- Do pair the CPU profile with the waiting events (`contention-by-site`, `ThreadPark`, socket reads) before concluding "it is not the JVM", because execution samples include only threads running Java code [Src: JDK 25, `jfr metadata`](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jfr.html) [Lab: ContentionEventTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s06/ContentionEventTest.java).
- Do give custom events on hot paths a `@Threshold` and fill expensive fields only when `shouldCommit()` is true, because a commit per call floods the recording and `shouldCommit()` is false for events that would be discarded [Doc: Java 25 API, Event](https://docs.oracle.com/en/java/javase/25/docs/api/jdk.jfr/jdk/jfr/Event.html) [Lab: CustomEventTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s06/CustomEventTest.java).
- Do use method timing (`method-timing=<filter>`) to confirm a fix or count calls of a handful of methods, and sampling to find them, because instrumentation gives exact counts but its cost grows with the methods and calls it covers [Doc: JEP 520](https://openjdk.org/jeps/520) [Lab: MethodTimingTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s06/MethodTimingTest.java).
- Do put the repository and the dump files on a mounted volume with a size limit, because the defaults are the temporary directory and no size or age limit [Doc: java man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html).
- **Security:** treat a recording file as sensitive production data, because a default recording contains every system property, every environment variable at start-up and the JVM arguments, verbatim (a `-D…password=…` flag and an API token in the environment came back from the file in the lab), plus `jdk.SystemProcess` events, enabled in both settings files, which in a manual run (2026-12-12) listed the command lines of other processes on the host, including a `jcmd` invocation with its arguments [Lab: JfrCommandsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s06/JfrCommandsTest.java) [Src: JDK 25, default.jfc](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.jfr/share/conf/jfr/default.jfc). Restrict who can read the repository and the dumps, keep secrets out of flags and system properties (a secret the application reads from a mounted file is not part of these events), and run `jfr scrub --exclude-events InitialSystemProperty,InitialEnvironmentVariable,SystemProcess` before sharing a file; scrubbing removes only the named event types, so in the lab the secret was still in `jdk.JVMInformation`'s `jvmArguments` after it [Doc: jfr man page, scrub](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jfr.html) [Lab: JfrCommandsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s06/JfrCommandsTest.java).
- Do not build a production "profiler" on periodic `Thread.getAllStackTraces()` or `jstack` loops, because every snapshot is a safepoint operation that pauses all threads and its samples carry safepoint bias; JFR's sampler was designed to avoid both [Lab: SafepointBiasTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s06/SafepointBiasTest.java) [Doc: JEP 518](https://openjdk.org/jeps/518).

### Misconceptions and traps

- *"Profilers are too expensive for production."* True for instrumenting profilers that time every call, and for stack-dump loops that stop the JVM at a safepoint each time. JFR's default settings are documented as "typically less than 1 % overhead" and "safe for continuous use in production", and its sampling cost depends on the sampling rate, not on the application's call rate [Src: JDK 25, default.jfc](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.jfr/share/conf/jfr/default.jfc) [Doc: JEP 328](https://openjdk.org/jeps/328). The myth comes from older agent-based profilers and from debuggers, which do slow a process down.
- *"JFR needs a commercial license."* Once true: until Java 11, Flight Recorder was "a commercial feature of the Oracle JDK". Now: it is part of OpenJDK [Final since Java 11, JEP 328] and ships in every JDK 11+ build, including the lab's Temurin 25 [Doc: JEP 328](https://openjdk.org/jeps/328). The myth survives in runbooks written for Java 8, and in old flags: JDK 25 lists `-XX:+FlightRecorder` among its deprecated options, noting that it "has not been required" since JDK 8u40 [Doc: java man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html).
- *"The method at the top of a CPU profile is the one to optimize."* The top of a hot-methods table is self time; the decision is about the path. A method can be first because it is called far too often (by a caller that should cache the result) or because the work it does is not needed at all; JEP 518's own example is that making a method that takes 0.1% of the time ten times faster saves 0.09% [Doc: JEP 518](https://openjdk.org/jeps/518). The trap comes from reading the table instead of the stacks; the lab's `Checkout.place` appears with one sample of its own while its call to `quote` takes the CPU (Code above).
- *"A CPU profile shows why the service is slow."* It shows where *running* threads spend CPU. A service that is slow because its threads wait for a pool, a lock or a socket has an unremarkable CPU profile; the waiting shows in `JavaMonitorEnter`, `ThreadPark` and I/O events and in thread dumps ([§7](#7-thread-dumps-states-deadlocks-and-contention)) [Src: JDK 25, `jfr metadata`](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jfr.html). The confusion comes from "profile" meaning both "CPU profile" and "latency profile".
- *"JFR samples are taken at safepoints, so they are biased like every sampler."* Before Java 25 JFR walked stacks asynchronously, away from safepoints, precisely to avoid that bias; since Java 25 [Changed in Java 25: JFR's sampler walks stacks cooperatively, JEP 518] it walks them at the next safepoint poll but from a program counter recorded at the sample time, adjusting for the bias, with the documented exception of intrinsics [Doc: JEP 518](https://openjdk.org/jeps/518). The myth mixes JFR up with samplers built on thread dumps, which are biased: every `Thread.getAllStackTraces()` is a `ThreadDump` safepoint [Lab: SafepointBiasTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s06/SafepointBiasTest.java).

Questions that drill this section: [Q10.13](#q10-13), [Q10.14](#q10-14), [Q10.15](#q10-15); the CPU-spike incident that uses it is [Q10.29](#q10-29).

## 7. Thread dumps: states, deadlocks and contention
<!-- ledger: data-storage-md-01-07, honeywell-optum-md-01-26 -->
### The problem it solves

The health check passes, CPU sits at 5%, memory is flat, and no request completes. Metrics show only that requests go in and nothing comes out; logs show nothing because nothing is happening. A CPU profile ([§6](#6-profiling-with-jdk-flight-recorder-and-mission-control)) looks healthy, because a CPU profile shows threads that run, and here none do. The question is not "where is the time spent?" but "what is every thread waiting for, and who holds it?".

A thread dump answers that question. It is a snapshot of every platform thread in the JVM: its name, its state, its stack, the locks it holds and the lock it is waiting for. HotSpot also runs a deadlock detector over the same snapshot and prints any cycle it finds at the end. Reading dumps is the skill that turns "the service is stuck" into "48 request threads are waiting for a connection pool whose only free connection is held by a thread reading from a database that stopped answering". This section teaches how to capture dumps, how to read one entry, what each state and lock line means, and what a dump cannot see. Deadlock theory (why cycles form and how lock ordering prevents them) is module [12 § 4](12-concurrency-locks-atomics-collections.md#4-deadlock-livelock-and-starvation-conditions-lock-ordering-and-detection)'s; here we only read what a deadlock looks like.

### Mental model

Think of a thread dump as a photograph of a factory floor taken at one instant. Every worker is in the photo, with a label saying what they are doing: working at a machine, queueing at a door someone else has locked, or sitting by a phone waiting for a call. One photo cannot tell you whether a worker is stuck or just paused for a second; three photos a few seconds apart can. A worker in the same pose in all three is stuck, and the door they queue at has a name tag saying who is inside.

The *state* says *why* a thread is not running; the *lock line* names *what* it waits for. The states come from `java.lang.Thread.State`, and each state that means "not running" has its own lock line in a HotSpot dump [Doc: Java 25 API, Thread.State](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Thread.State.html) [Src: HotSpot jdk-25-ga, vframe.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/vframe.cpp):

```mermaid
stateDiagram-v2
    [*] --> NEW
    NEW --> RUNNABLE: start
    RUNNABLE --> BLOCKED: enter a monitor another thread holds
    BLOCKED --> RUNNABLE: monitor acquired
    RUNNABLE --> WAITING: wait, join, park
    WAITING --> BLOCKED: notified, must re-enter the monitor
    WAITING --> RUNNABLE: unparked
    RUNNABLE --> TIMED_WAITING: sleep, wait or park with a timeout
    TIMED_WAITING --> RUNNABLE: timeout or wake-up
    RUNNABLE --> TERMINATED: run returns
    TERMINATED --> [*]
    note right of BLOCKED
        dump line - waiting to lock
        or - waiting to re-lock in wait
    end note
    note right of WAITING
        dump line - waiting on
        or - parking to wait for
    end note
    note left of RUNNABLE
        no lock line
        may be blocked in native I/O
    end note
```

What to notice: `BLOCKED` is reserved for one thing, waiting to enter (or re-enter) a `synchronized` monitor; every `java.util.concurrent` lock, semaphore, queue and future parks the thread instead, so it shows as `WAITING` or `TIMED_WAITING` with a "parking to wait for" line. And `RUNNABLE` has no lock line at all, because the JVM does not know whether a thread in native code is computing or waiting for the network.

### How it actually works

**Capturing a dump.** There are four ways to get one, all from the same JVM machinery ([§5](#5-the-diagnostic-command-line-tools-jcmd-jstack-jmap-jstat-and-jinfo) explains the attach channel) [Doc: jcmd man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html) [Doc: jstack man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jstack.html):

| Way | Command | Output goes to | Locks of `java.util.concurrent` held |
|---|---|---|---|
| `jcmd` (recommended) | `jcmd <pid> Thread.print [-l] [-e]` | the caller | with `-l` |
| `jstack` | `jstack [-l] <pid>` | the caller | with `-l` ("additional information about locks") |
| `SIGQUIT` | `kill -3 <pid>`, or Ctrl+\ in the console | the **target's** standard output | with `-XX:+PrintConcurrentLocks` |
| New-format dump | `jcmd <pid> Thread.dump_to_file [-format=json] <file>` | a file the target writes | yes, in Java 25 |

`jstack`'s man page marks it "experimental and unsupported" [Doc: jstack man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jstack.html). `kill -3` is the fallback when attach is disabled or broken: the JVM prints the dump, then the deadlock report and a heap summary, to its own standard output, and keeps running; in the lab the dump arrived in the child's output with "Found 1 deadlock." and the `Heap` section, and the child was still alive afterwards [Lab: QuitSignalTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s07/QuitSignalTest.java) [Doc: JDK 25 Troubleshooting Guide, Troubleshoot Process Hangs and Loops](https://docs.oracle.com/en/java/javase/25/troubleshoot/troubleshoot-process-hangs-loops.html). The guide adds that with `-XX:+PrintConcurrentLocks` this handler also lists concurrent locks [Doc: JDK 25 Troubleshooting Guide, Diagnostic Tools](https://docs.oracle.com/en/java/javase/25/troubleshoot/diagnostic-tools.html). In-process, `ThreadMXBean.dumpAllThreads(lockedMonitors, lockedSynchronizers)` returns the same information as `ThreadInfo` objects "for all live platform threads" [Doc: Java 25 API, ThreadMXBean](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/ThreadMXBean.html).

**What it costs.** `Thread.print` has "Medium" impact, which `jcmd help` qualifies as "Depends on the number of threads" [Doc: jcmd man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html). It runs as two VM operations at a safepoint, `PrintThreads` and `FindDeadlocks` ([§5](#5-the-diagnostic-command-line-tools-jcmd-jstack-jmap-jstat-and-jinfo)), so every Java thread is stopped while the dump is written, and a thread running compiled code appears at the safepoint poll where it stopped, not at an arbitrary instruction ([09 §9](09-jvm-garbage-collection.md#9-safepoints-and-time-to-safepoint), [§6](#6-profiling-with-jdk-flight-recorder-and-mission-control) on safepoint bias) [Src: HotSpot jdk-25-ga, vmOperations.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/vmOperations.cpp). A few dumps during an incident cost a few short pauses; a dump every second from a script is a self-inflicted latency problem.

**Anatomy of one entry.** This is a real entry from the lab, a thread waiting for a cache monitor that another thread holds [Lab: ThreadStatesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s07/ThreadStatesTest.java):

```text
"cache-reader-1" #30 [3421] daemon prio=5 os_prio=0 cpu=0.35ms elapsed=3.23s tid=0x00007f26e00fa5b0 nid=3421 waiting for monitor entry  [0x00007f26b9bfe000]
   java.lang.Thread.State: BLOCKED (on object monitor)
	at dev.interview.jvm.m10.s07.BusyService.readCache(BusyService.java:105)
	- waiting to lock <0x00000000ffd1f558> (a dev.interview.jvm.m10.s07.BusyService$PriceCache)
	at dev.interview.jvm.m10.s07.BusyService$$Lambda/0x0000000017043000.run(Unknown Source)
	at java.lang.Thread.runWith(java.base@25.0.5.1/Thread.java:1487)
	at java.lang.Thread.run(java.base@25.0.5.1/Thread.java:1474)
```

Reading the header left to right, each field is printed by HotSpot's thread printing code [Src: HotSpot jdk-25-ga, javaThread.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/javaThread.cpp) [Src: HotSpot jdk-25-ga, thread.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/thread.cpp) [Src: HotSpot jdk-25-ga, osThreadBase.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/osThreadBase.cpp):

- `"cache-reader-1"`: the thread's name, the single most useful field, which is why pools must name their threads.
- `#30`: the Java thread id (`Thread.threadId()`). `[3421]`: the operating system's thread id, the same number as `nid`.
- `daemon`, `prio=5`: the `Thread` flags; `os_prio`: the native priority.
- `cpu=0.35ms elapsed=3.23s`: CPU time the thread has used and time since it started. Two dumps a few seconds apart show whether `cpu` grew: a thread whose `cpu` keeps growing is working, one whose `cpu` is flat is waiting, whatever its state says.
- `tid=0x…`: the address of HotSpot's internal thread structure, useful only to JVM developers.
- `nid=3421`: the native thread id. On Linux it is the kernel thread id, the number `top -H` and `/proc/<pid>/task/` list: in the lab, `/proc/<pid>/task/<nid>/comm` held the thread's name (Linux keeps the first 15 characters) [Lab: ThreadStatesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s07/ThreadStatesTest.java). JDK 25 prints it in decimal, so it matches `top -H` directly; JDK 17 printed it in hex (Version notes below).
- `waiting for monitor entry`: HotSpot's own view of the native thread (`runnable`, `waiting on condition`, `in Object.wait()`, `waiting for monitor entry`, `sleeping`). It is not the Java state and the two can disagree: the lab's `Reference Handler` header says `waiting on condition` while its state line says `RUNNABLE` [Lab: ThreadStatesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s07/ThreadStatesTest.java). Read the state line.
- `[0x…]`: "an estimate of the valid stack region for the thread" [Doc: JDK 25 Troubleshooting Guide, Diagnostic Tools](https://docs.oracle.com/en/java/javase/25/troubleshoot/diagnostic-tools.html).

`Thread.print -e` adds `allocated=` and `defined_classes=` to each Java thread's header [Src: HotSpot jdk-25-ga, thread.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/thread.cpp).

**The states.** `Thread.State` has six values, and the Javadoc says exactly which calls put a thread in each [Doc: Java 25 API, Thread.State](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Thread.State.html):

| State | Javadoc meaning | Typical cause in a service | Lock line in the dump |
|---|---|---|---|
| `NEW` | not yet started | — | none |
| `RUNNABLE` | "executing in the Java virtual machine but it may be waiting for other resources from the operating system such as processor" | computing, **or blocked in a socket or file read** | none |
| `BLOCKED` | "waiting for a monitor lock" to enter a `synchronized` block, or to reenter one after `Object.wait` | contention on a `synchronized` method or block | `- waiting to lock <a>`, or `- waiting to re-lock in wait() <a>` |
| `WAITING` | `Object.wait()` or `Thread.join()` without timeout, `LockSupport.park()` | idle pool workers, `Future.get()`, `ReentrantLock`, `Semaphore`, `BlockingQueue.take()` | `- waiting on <a>` (wait) or `- parking to wait for <a>` (park) |
| `TIMED_WAITING` | `Thread.sleep`, `wait`/`join`/`parkNanos`/`parkUntil` with a timeout | sleeps, polls, `get(timeout)`, idle pool workers with keep-alive | as `WAITING`, or none for `sleep` |
| `TERMINATED` | "has completed execution" | — | none |

The dump adds a reason in parentheses after the state: `(on object monitor)` for `wait` and monitor entry, `(parking)` for `park`, `(sleeping)` for `sleep`. In the lab: five threads waiting for a one-permit `Semaphore` were `WAITING (parking)` on the same `Semaphore$NonfairSync` address; three threads trying to enter a monitor were `BLOCKED (on object monitor)` with `waiting to lock` on the address the owner's frame shows as `locked`; and a thread reading from a socket that never answers was `RUNNABLE`, in `java.net.Socket$SocketInputStream.read` [Lab: ThreadStatesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s07/ThreadStatesTest.java).

**The lock lines.** For each frame, HotSpot prints the monitors that frame holds or wants, and for the top frame what the thread is blocked on [Src: HotSpot jdk-25-ga, vframe.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/vframe.cpp):

- `- locked <0x…> (a Class)`: this frame entered that monitor and has not left it.
- `- waiting to lock <0x…>`: the thread is blocked entering the monitor (state `BLOCKED`).
- `- waiting on <0x…>`: the thread is inside `Object.wait()` on that object and released it while waiting.
- `- waiting to re-lock in wait() <0x…>`: the thread was notified (or timed out) but must re-enter the monitor before `wait()` returns, and another thread holds it; the state is `BLOCKED`. In the lab the notifier kept the monitor after `notifyAll()`, and the waiter showed exactly this line with the address the notifier's frame shows as `locked` [Lab: ThreadStatesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s07/ThreadStatesTest.java).
- `- parking to wait for <0x…> (a java.util.concurrent.…)`: the thread called `LockSupport.park` and the line names the "park blocker", the synchronizer it parked for (the `ReentrantLock`'s or `Semaphore`'s internal `Sync` object).
- `- eliminated <…>`: a lock C2 removed because the object never escaped the thread ([08 §3](08-jvm-memory-and-class-loading.md#3-allocation-tlabs-escape-analysis-and-scalar-replacement) on escape analysis).
- `- waiting on the Class initialization monitor for <class>`: the thread waits for another thread to finish a static initializer ([Q08.13](08-jvm-memory-and-class-loading.md#q08-13)).

A frame that called `Object.wait()` still shows `- locked <a>` for the same object a few frames down, because the frame did enter it; the `waiting on` line at the top is what is true now (the lab's `notified-waiter` entry shows both).

**Ownable synchronizers and `-l`.** A `synchronized` monitor records its owner, so a dump can always say who holds it. A `java.util.concurrent` lock is an ordinary Java object; the JVM can name its owner only for an *ownable synchronizer*, "a synchronizer that may be exclusively owned by a thread and uses `AbstractOwnableSynchronizer`", such as `ReentrantLock` and the write lock (but not the read lock) of `ReentrantReadWriteLock` [Doc: Java 25 API, LockInfo](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/LockInfo.html). `Thread.print -l` adds a `Locked ownable synchronizers:` list to each entry, which is how you find the thread that holds a `ReentrantLock` others are parked on; without `-l` that list is absent, but the deadlock report still covers ownable synchronizers [Lab: ThreadDumpTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s07/ThreadDumpTest.java). A `Semaphore` permit, a pooled connection or a `CountDownLatch` has no owner at all: in the lab, the thread holding the pool's only permit showed nothing that tied it to the five threads waiting for it [Lab: ThreadStatesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s07/ThreadStatesTest.java).

**The deadlock report.** After the threads, `Thread.print` (and `kill -3`) runs a cycle search over the "waits for a lock owned by" relation and prints each cycle it finds [Src: HotSpot jdk-25-ga, threadService.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/services/threadService.cpp) [Doc: JDK 25 Troubleshooting Guide, Diagnostic Tools](https://docs.oracle.com/en/java/javase/25/troubleshoot/diagnostic-tools.html). From the lab's two transfers that lock two accounts in opposite order [Lab: ThreadDumpTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s07/ThreadDumpTest.java):

```text
Found one Java-level deadlock:
=============================
"transfer-a-to-b":
  waiting to lock monitor 0x00007fcef00012a0 (object 0x00000000ffd21670, a dev.interview.jvm.m10.s07.Account),
  which is held by "transfer-b-to-a"

"transfer-b-to-a":
  waiting to lock monitor 0x00007fcef4000f30 (object 0x00000000ffd21628, a dev.interview.jvm.m10.s07.Account),
  which is held by "transfer-a-to-b"

Java stack information for the threads listed above:
===================================================
"transfer-a-to-b":
	at dev.interview.jvm.m10.s07.Account.transferTo(Account.java:29)
	- waiting to lock <0x00000000ffd21670> (a dev.interview.jvm.m10.s07.Account)
	- locked <0x00000000ffd21628> (a dev.interview.jvm.m10.s07.Account)
	…
Found 1 deadlock.
```

For `ReentrantLock` cycles the wording is `waiting for ownable synchronizer 0x…, (a java.util.concurrent.locks.ReentrantLock$NonfairSync), which is held by "…"`. When there is no cycle, nothing is printed: there is no "no deadlocks found" line. The same search is available in-process: `ThreadMXBean.findDeadlockedThreads()` finds cycles of platform threads over monitors and ownable synchronizers, `findMonitorDeadlockedThreads()` over monitors only; both return `null`, not an empty array, when there is none, and both say "Cycles that include virtual threads are not found" [Doc: Java 25 API, ThreadMXBean](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/ThreadMXBean.html) [Lab: DeadlockDetectorTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s07/DeadlockDetectorTest.java).

**What the detector cannot see.** It finds only cycles of threads waiting for locks *the JVM knows the owner of*. It does not report: a class-initialization deadlock (the threads are `RUNNABLE` and `findDeadlockedThreads()` returns none, [Q08.13](08-jvm-memory-and-class-loading.md#q08-13)) [Lab: ClassInitDeadlockTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s04/ClassInitDeadlockTest.java); a wait on a `Semaphore`, a latch, a queue or a pool, which has no owner (pool starvation, [Q10.18](#q10-18)) [Lab: ThreadStatesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s07/ThreadStatesTest.java); a cycle through a read lock, which is not an ownable synchronizer [Doc: Java 25 API, LockInfo](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/LockInfo.html); a cycle through a virtual thread [Doc: Java 25 API, ThreadMXBean](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/ThreadMXBean.html); and a deadlock that crosses a process boundary, such as two transactions waiting for each other's row locks in the database, where each Java thread is `RUNNABLE` in a socket read. When the dump finds no deadlock, the Troubleshooting Guide's advice is to look at the threads in `Object.wait()` and their callers: a monitor "that is never notified" is a logic bug, not a deadlock [Doc: JDK 25 Troubleshooting Guide, Troubleshoot Process Hangs and Loops](https://docs.oracle.com/en/java/javase/25/troubleshoot/troubleshoot-process-hangs-loops.html).

**Threads you can skip.** Every dump lists the JVM's own threads: `VM Thread` (runs the safepoint operations, including the dump itself), the GC threads (`GC Thread#0`, `G1 Conc#0` and others, depending on the collector, [09](09-jvm-garbage-collection.md)), `C1 CompilerThread0`/`C2 CompilerThread0` ([§1](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation)), `Reference Handler`, `Finalizer` and `Common-Cleaner` (reference processing, finalization and `Cleaner` actions, [09 §7](09-jvm-garbage-collection.md#7-reference-types-cleaner-and-the-end-of-finalization)), `Signal Dispatcher` and `Attach Listener` (the attach channel, [§5](#5-the-diagnostic-command-line-tools-jcmd-jstack-jmap-jstat-and-jinfo)) [Lab: ThreadStatesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s07/ThreadStatesTest.java). They matter only when they are the problem: a `Finalizer` thread always busy in one `finalize()` method means finalizable objects pile up, and a `VM Thread` stuck in `SafepointSynchronize::begin` (visible only in a mixed native stack from `jhsdb jstack --mixed`) means the JVM cannot reach a safepoint [Doc: JDK 25 Troubleshooting Guide, Troubleshoot Process Hangs and Loops](https://docs.oracle.com/en/java/javase/25/troubleshoot/troubleshoot-process-hangs-loops.html).

**Virtual threads.** `Thread.print`, `jstack` and `kill -3` list only platform threads; JEP 444 decided not to extend the traditional dump and added `jcmd <pid> Thread.dump_to_file -format=json <file>`, which lists virtual threads grouped by their container and "does not pause the application" [Doc: JEP 444](https://openjdk.org/jeps/444). In the lab, a sleeping virtual thread was absent from `Thread.print` and present in the JSON dump with `"virtual": true` [Lab: ThreadStatesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s07/ThreadStatesTest.java). In Java 25 that dump also includes lock information (`blockedOn`, `waitingOn`, `parkBlocker`, `monitorsOwned`) but "does not print information about deadlocks" [Doc: JDK 25 release notes, JDK-8356870](https://www.oracle.com/java/technologies/javase/25-relnote-issues.html) [Lab: ThreadDumpTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s07/ThreadDumpTest.java). Reading dumps of millions of virtual threads is [14](14-concurrency-virtual-threads.md)'s topic.

### Code

**Capturing dumps during an incident.** The approach: take several dumps a few seconds apart from the affected instance, keep them with timestamps, and compare. The steps:

1. Find the process id (`jcmd` with no arguments lists local JVMs, [§5](#5-the-diagnostic-command-line-tools-jcmd-jstack-jmap-jstat-and-jinfo)).
2. Take three dumps with `-l`, five seconds apart, each to its own timestamped file.
3. If virtual threads are in use, add one JSON dump.
4. If attach fails, send `SIGQUIT` and read the dump from the container log.

```bash
pid=$(jcmd | awk '/orders-service/ {print $1}')
for i in 1 2 3; do
  jcmd "$pid" Thread.print -l > "threads-$(date +%s).txt"
  sleep 5
done
jcmd "$pid" Thread.dump_to_file -format=json "/dumps/threads-$(date +%s).json"   # includes virtual threads
kill -3 "$pid"    # fallback: the dump goes to the JVM's stdout (the container log), the JVM keeps running
```

Then, for each file: count threads per state (`grep -c 'State: BLOCKED'`), find the lock address most threads wait for (`grep 'waiting to lock\|parking to wait for' | sort | uniq -c | sort -rn`), search for that address with `- locked` (or under `Locked ownable synchronizers:`) to find the owner, and read the owner's stack: the owner is the thread to fix. [Exercise 10.2](#ex10-2) builds this analysis as a parser.

**A deadlock check inside the service.** The approach: the same cycle search the dump runs, called through `ThreadMXBean`, so a watchdog or a health indicator can report a deadlock with the names of the threads and locks, without anyone attaching a tool. The steps:

1. Call `findDeadlockedThreads()` (not `findMonitorDeadlockedThreads()`, which misses `ReentrantLock` cycles) and treat `null` as "no deadlock".
2. Ask for the `ThreadInfo` of those ids without stack traces or lock lists (cheaper), and skip `null` entries, because a thread that ended between the two calls has no `ThreadInfo` [Doc: Java 25 API, ThreadMXBean](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/ThreadMXBean.html).
3. Keep the name, the state, the lock it waits for and the name of the thread that holds it.

```java
package dev.interview.jvm.m10.s07;

import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

// In-process deadlock check, the API behind a health indicator or a watchdog log line: which platform threads are
// in a cycle, what each one waits for, and who holds it. It uses findDeadlockedThreads, which covers monitors and
// ownable synchronizers (ReentrantLock, the write lock of ReentrantReadWriteLock); findMonitorDeadlockedThreads
// covers monitors only.
public final class DeadlockDetector {

    private final ThreadMXBean threads;

    public DeadlockDetector(ThreadMXBean threads) {
        this.threads = threads;
    }

    public record DeadlockedThread(String name, Thread.State state, String waitingFor, String heldBy) {}

    public List<DeadlockedThread> find() {
        long[] ids = threads.findDeadlockedThreads(); // null, not an empty array, when there is no deadlock
        if (ids == null) {
            return List.of();
        }
        return Arrays.stream(threads.getThreadInfo(ids, false, false))
                .filter(Objects::nonNull) // a thread that ended between the two calls has no ThreadInfo
                .map(DeadlockDetector::describe)
                .toList();
    }

    private static DeadlockedThread describe(ThreadInfo info) {
        return new DeadlockedThread(
                info.getThreadName(), info.getThreadState(), info.getLockName(), info.getLockOwnerName());
    }
}
```
<sub>Source: [labs/jvm/src/main/java/dev/interview/jvm/m10/s07/DeadlockDetector.java](../labs/jvm/src/main/java/dev/interview/jvm/m10/s07/DeadlockDetector.java)</sub>

`getLockName()` is the lock's class name, `@`, and its identity hash in hex [Doc: Java 25 API, LockInfo](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/LockInfo.html). A child JVM that deadlocks two of its own threads and runs this check printed (hashes removed) [Lab: DeadlockDetectorTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s07/DeadlockDetectorTest.java):

```text
before=null
transfer-a-to-b BLOCKED waits-for=dev.interview.jvm.m10.s07.Account held-by=transfer-b-to-a
transfer-b-to-a BLOCKED waits-for=dev.interview.jvm.m10.s07.Account held-by=transfer-a-to-b
monitors-only=2
```

With two `ReentrantLock`s instead, the threads were `WAITING`, the lock was `java.util.concurrent.locks.ReentrantLock$NonfairSync`, and `findMonitorDeadlockedThreads()` found nothing (`monitors-only=0`) [Lab: DeadlockDetectorTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s07/DeadlockDetectorTest.java). The test runs the deadlock in a child JVM because a monitor deadlock can never be undone: left in the test JVM, it would change what every later deadlock check sees.

### Failure modes and operations

- **One dump read as the truth.** A single dump cannot tell "stuck" from "busy". A thread in `RUNNABLE` in a hot method may be looping or may have arrived there a microsecond ago; a thread `BLOCKED` once may be normal contention. The Troubleshooting Guide's advice for loops is "a sequence of thread dumps" and to start with the `RUNNABLE` threads [Doc: JDK 25 Troubleshooting Guide, Troubleshoot Process Hangs and Loops](https://docs.oracle.com/en/java/javase/25/troubleshoot/troubleshoot-process-hangs-loops.html). Take three or more, seconds apart, and compare the same thread across them: same frame and flat `cpu=` means stuck waiting, same frame and growing `cpu=` means a loop. For CPU questions, a JFR recording ([§6](#6-profiling-with-jdk-flight-recorder-and-mission-control)) samples far more often at far less cost than repeated dumps.
- **Cost under load.** Each dump is a stop-the-world safepoint operation whose cost "depends on the number of threads" [Doc: jcmd man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html); a JVM with thousands of platform threads produces a large dump and a longer pause, and a script dumping every second adds those pauses to the latency it is trying to explain. Time-to-safepoint problems ([09 §9](09-jvm-garbage-collection.md#9-safepoints-and-time-to-safepoint)) delay the dump too.
- **Anonymous threads.** A dump of 200 threads named `pool-3-thread-7` says nothing about which pool is starved. Name every pool's threads with a `ThreadFactory` (module [13 § 1](13-concurrency-executors-and-completablefuture.md#1-the-executor-framework-submitting-tasks-instead-of-starting-threads)); the name is the first field of every entry and the only one that links a thread to the code that created it.
- **Waiting that has no owner.** Pool starvation, a `CountDownLatch` that is never counted down and a `Future` that never completes show as many threads `WAITING (parking)` on one address, no deadlock report and no owner: the culprit is the thread that *should* release the resource, which has no lock line pointing at it. In the lab, the thread holding the only permit was `RUNNABLE` in a socket read, and nothing in the dump linked it to the five waiters [Lab: ThreadStatesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s07/ThreadStatesTest.java); the link comes from knowing the code (the pool's acquire and release sites). [Q10.18](#q10-18) is this incident.
- **Virtual threads missing.** A service on virtual threads may show a handful of carrier threads in `Thread.print` while thousands of requests wait; use `Thread.dump_to_file` [Doc: JEP 444](https://openjdk.org/jeps/444) [Lab: ThreadStatesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s07/ThreadStatesTest.java).
- **A JVM that does not answer.** If `jcmd` times out and `kill -3` prints nothing, the JVM cannot reach a safepoint or its attach thread is stuck; the Troubleshooting Guide calls this a likely VM or library bug and points to `jhsdb jstack --mixed` and a core dump ([§5](#5-the-diagnostic-command-line-tools-jcmd-jstack-jmap-jstat-and-jinfo)) [Doc: JDK 25 Troubleshooting Guide, Troubleshoot Process Hangs and Loops](https://docs.oracle.com/en/java/javase/25/troubleshoot/troubleshoot-process-hangs-loops.html).
- **Configuration, observability and deployment.** Configuration: nothing to enable; `Thread.print` needs only the attach mechanism (on by default, [§5](#5-the-diagnostic-command-line-tools-jcmd-jstack-jmap-jstat-and-jinfo)), and `-XX:+PrintConcurrentLocks` adds concurrent locks to the `SIGQUIT` dump [Doc: JDK 25 Troubleshooting Guide, Diagnostic Tools](https://docs.oracle.com/en/java/javase/25/troubleshoot/diagnostic-tools.html). Observability: the dump is the observation; between incidents, `ThreadMXBean` exposes thread counts per state and the deadlock check above for dashboards and alerts (metrics are module [44](44-observability-logging-metrics-slos.md)'s). Deployment: take dumps *before* restarting a stuck instance, because a restart destroys the evidence, and in Kubernetes take them before the liveness probe kills the pod ([§11](#11-a-troubleshooting-playbook-cpu-spikes-slow-leaks-and-peak-hour-oom)).

> [!NOTE]
> **Framework vs language.** The thread states are Java's: `Thread.State` is part of the Java SE API, with the calls that lead to each state specified in its Javadoc, and `ThreadMXBean`/`ThreadInfo`/`LockInfo` are the `java.management` API that any JVM provides [Doc: Java 25 API, Thread.State](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Thread.State.html) [Doc: Java 25 API, ThreadMXBean](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/ThreadMXBean.html). The dump text is HotSpot's: the header fields, the lock-line wording, the deadlock report and the `nid` format are whatever the JDK's C++ code prints, and they have changed between releases (see the Version notes) [Src: HotSpot jdk-25-ga, vframe.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/vframe.cpp). Frameworks add only access paths and names: serving dumps over HTTP through Actuator is module [21](21-spring-boot-actuator-and-operations.md)'s topic, and a thread pool's names come from whoever built the pool (module [13 § 1](13-concurrency-executors-and-completablefuture.md#1-the-executor-framework-submitting-tasks-instead-of-starting-threads)). A script that parses dumps therefore depends on the JDK version, and the JSON format of `Thread.dump_to_file`, which has a published schema, is the stable input for tools [Doc: Java 25 API, HotSpotDiagnosticMXBean](https://docs.oracle.com/en/java/javase/25/docs/api/jdk.management/com/sun/management/HotSpotDiagnosticMXBean.html).

> [!NOTE]
> **Version notes.** Java 8 → 17: `nid` was printed in hex (`nid=0x1a2b`), so matching a `top -H` thread id meant converting it [Src: HotSpot jdk8u, osThread.cpp](https://github.com/openjdk/jdk8u/blob/master/hotspot/src/share/vm/runtime/osThread.cpp) [Src: HotSpot jdk-17-ga, osThread.cpp](https://github.com/openjdk/jdk/blob/jdk-17-ga/src/hotspot/share/runtime/osThread.cpp). Java 18: `nid` became decimal [Src: HotSpot jdk-18-ga, osThread.cpp](https://github.com/openjdk/jdk/blob/jdk-18-ga/src/hotspot/share/runtime/osThread.cpp). Java 19: the header gained the OS thread id in brackets after the Java id (`#30 [3421]`) [Src: HotSpot jdk-19-ga, thread.cpp](https://github.com/openjdk/jdk/blob/jdk-19-ga/src/hotspot/share/runtime/thread.cpp). Java 21: virtual threads [Final since Java 21, JEP 444], and with them `jcmd Thread.dump_to_file` with JSON, the only dump that lists them [Doc: JEP 444](https://openjdk.org/jeps/444). Java 25 (default): that dump also carries lock information, still without a deadlock report [Doc: JDK 25 release notes, JDK-8356870](https://www.oracle.com/java/technologies/javase/25-relnote-issues.html); `ThreadMXBean`'s deadlock methods are documented to cover platform threads only [Doc: Java 25 API, ThreadMXBean](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/ThreadMXBean.html).

### Best practices and anti-patterns

- Do take at least three dumps a few seconds apart and compare each thread across them, because one snapshot cannot separate a stuck thread from a busy one, and the `cpu=` field only means something as a difference [Doc: JDK 25 Troubleshooting Guide, Troubleshoot Process Hangs and Loops](https://docs.oracle.com/en/java/javase/25/troubleshoot/troubleshoot-process-hangs-loops.html).
- Do use `jcmd <pid> Thread.print -l`, because `-l` is what names the owner of a `ReentrantLock` others are parked on, and `jcmd` is the supported tool while `jstack` is "experimental and unsupported" [Doc: jstack man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jstack.html) [Lab: ThreadDumpTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s07/ThreadDumpTest.java).
- Do read a pile-up from the lock address to its owner: count the threads per `waiting to lock`/`parking to wait for` address, then find the thread that shows that address as `locked` (or under `Locked ownable synchronizers`), because the owner's stack is where the fix is, and the waiters only show the symptom [Lab: ThreadStatesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s07/ThreadStatesTest.java).
- Do name every thread pool's threads after its purpose, because the thread name is the only field that ties an entry to the code that started it (module [13 § 1](13-concurrency-executors-and-completablefuture.md#1-the-executor-framework-submitting-tasks-instead-of-starting-threads)).
- Do capture the dumps before restarting a stuck instance, because the restart clears the only evidence of what the threads were waiting for.
- Do use `Thread.dump_to_file -format=json` for services that run virtual threads, because `Thread.print` lists only platform threads [Doc: JEP 444](https://openjdk.org/jeps/444) [Lab: ThreadStatesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s07/ThreadStatesTest.java).
- Do call `findDeadlockedThreads()`, not `findMonitorDeadlockedThreads()`, in a watchdog, because only the first finds `ReentrantLock` cycles, and handle its `null` result [Lab: DeadlockDetectorTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s07/DeadlockDetectorTest.java).
- Do not poll thread dumps continuously as a monitoring or profiling tool, because every dump is a safepoint pause whose cost grows with the thread count; use JFR for continuous data ([§6](#6-profiling-with-jdk-flight-recorder-and-mission-control)) [Doc: jcmd man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html).
- **Security:** treat a thread dump as internal data and never serve it on a public endpoint, because it lists every class and method on every stack together with the exact JDK build (the lab's dumps start with `Full thread dump OpenJDK 64-Bit Server VM (25.0.5.1+2-LTS …)` and frames carry `java.base@25.0.5.1`), which maps the application's internals and its library versions for an attacker; thread names set from request data carry that data into the dump [Lab: ThreadDumpTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s07/ThreadDumpTest.java). Taking a dump needs the attach mechanism, which only the same OS user can use ([§5](#5-the-diagnostic-command-line-tools-jcmd-jstack-jmap-jstat-and-jinfo)); an HTTP endpoint that returns dumps bypasses that boundary and must be secured like any operations endpoint (module [21](21-spring-boot-actuator-and-operations.md)).

### Misconceptions and traps

- *"RUNNABLE means the thread is using CPU."* `RUNNABLE` means the thread is not waiting for a Java-level lock or condition; the Javadoc itself says it "may be waiting for other resources from the operating system" [Doc: Java 25 API, Thread.State](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Thread.State.html). A thread blocked in a socket read is `RUNNABLE` [Lab: ThreadStatesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s07/ThreadStatesTest.java), so a dump full of `RUNNABLE` request threads in `SocketInputStream.read` is a slow downstream, not a CPU problem; compare `cpu=` across dumps or look at the frame. The myth comes from the word "runnable", which in operating-system scheduling does mean "ready to use a CPU".
- *"The JVM detects every deadlock."* It detects cycles among platform threads over monitors and ownable synchronizers. Class-initialization deadlocks, starvation on semaphores and pools, cycles through read locks or virtual threads, and deadlocks through the database are not reported [Doc: Java 25 API, ThreadMXBean](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/ThreadMXBean.html) [Lab: ClassInitDeadlockTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s04/ClassInitDeadlockTest.java) [Lab: ThreadStatesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s07/ThreadStatesTest.java). The myth comes from the textbook two-`synchronized` example, which the detector does catch; "no deadlock found" means only "no cycle of the kinds it knows".
- *"BLOCKED and WAITING are the same."* `BLOCKED` is only for entering (or re-entering) a `synchronized` monitor someone else holds; `WAITING` is for `wait`, `join` and `park`, which covers every `java.util.concurrent` lock [Doc: Java 25 API, Thread.State](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Thread.State.html). The difference tells you the kind of lock: contention on a `ReentrantLock` never shows a single `BLOCKED` thread, and a `ReentrantLock` deadlock shows its threads as `WAITING (parking)` [Lab: ThreadDumpTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s07/ThreadDumpTest.java). The confusion comes from everyday English, where "blocked" and "waiting" mean the same thing.
- *"A thread in `Object.wait()` holds the lock, the dump says `locked`."* `wait()` releases the monitor; the `- locked` line further down the stack records only that the frame entered it, and the `- waiting on` line at the top is the current truth [Src: HotSpot jdk-25-ga, vframe.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/vframe.cpp) [Lab: ThreadStatesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s07/ThreadStatesTest.java). The trap comes from reading lock lines without their position in the stack.
- *"`nid` must be converted from hex to match `top -H`."* Once true: until Java 17, `nid` was hex [Src: HotSpot jdk-17-ga, osThread.cpp](https://github.com/openjdk/jdk/blob/jdk-17-ga/src/hotspot/share/runtime/osThread.cpp). Now: since Java 18 it is decimal, and since Java 19 the same number also appears in brackets after the Java thread id, so it matches `top -H` and `/proc/<pid>/task/<tid>` directly [Src: HotSpot jdk-18-ga, osThread.cpp](https://github.com/openjdk/jdk/blob/jdk-18-ga/src/hotspot/share/runtime/osThread.cpp) [Lab: ThreadStatesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s07/ThreadStatesTest.java). The `printf '%x'` step survives in runbooks written for Java 8 and 11.

Questions that drill this section: [Q10.16](#q10-16), [Q10.17](#q10-17), [Q10.18](#q10-18); the exercise is [Exercise 10.2](#ex10-2); the CPU-spike incident that starts from `top -H` and a dump is [Q10.29](#q10-29).

## 8. Heap dumps and memory leaks: capture, dominator trees and retained size
<!-- ledger: architect-md-04-09, data-storage-md-01-19, architect-md-04-10, architect-md-04-11, honeywell-optum-md-01-36, architect-md-04-12, architect-md-04-13, architect-md-04-14 -->
### The problem it solves

The heap graph of an order service has looked like a saw-tooth for a week: memory climbs, a collection drops it, it climbs again. Nobody worried, until someone noticed that the bottom of every tooth is a little higher than the day before. On the fourth day the service dies with `OutOfMemoryError: Java heap space`. Two proposals arrive in the incident channel within minutes: "restart it every night" and "double the heap". Both would make the graph look fine for a while, and neither says what is filling the heap.

The questions to answer are: is this a leak at all, or a working set that is simply bigger than the heap? If it is a leak, *which objects* keep the memory alive, and *which reference* keeps them alive? A class histogram ([§5](#5-the-diagnostic-command-line-tools-jcmd-jstack-jmap-jstat-and-jinfo)) answers part of it: it says `byte[]` takes most of the heap, which is true of nearly every Java heap. A heap dump answers the rest. It is a file holding every object in the heap with its fields and the references between them, and a heap analyser turns it into two answers: how much memory each object is responsible for (its *retained size*), and the chain of references from a GC root to it. This section covers when the evidence says "leak", how to capture a dump without losing it, and how the analysis works, independently of the tool that runs it. [Q10.22](#q10-22) is the whole multi-day hunt as an interview drill.

### Mental model

Think of the heap as a warehouse after closing time, and a heap dump as its full inventory: every box, its own weight, which boxes sit inside which, and the doors the trucks come through (the GC roots, [09 §1](09-jvm-garbage-collection.md#1-reachability-gc-roots-and-what-a-collector-guarantees)). A box's *shallow size* is the weight of the box itself. Its *retained size* is everything that would leave the warehouse if you threw that box out: the box, plus every box that can only be reached through it. A box that holds a single shelf key can be tiny and still be responsible for a whole room.

A *dominator* is that kind of gatekeeper: object X dominates object Y when every path from the roots to Y passes through X [Doc: Eclipse MAT, Dominator Tree](https://github.com/eclipse-mat/mat/blob/master/plugins/org.eclipse.mat.ui.help/concepts/dominatortree.html). Arrange the objects so that each one hangs under its nearest dominator and you get the *dominator tree*; the retained size of X is the total shallow size of X's subtree [Doc: Eclipse MAT, Shallow vs. Retained Heap](https://github.com/eclipse-mat/mat/blob/master/plugins/org.eclipse.mat.ui.help/concepts/shallowretainedheap.html). Here is a small session cache as an object graph, and its dominator tree, built by the lab's model [Lab: DominatorTreeTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/DominatorTreeTest.java):

```mermaid
flowchart TD
    subgraph objects["Object graph (references)"]
        R(("GC root: static field")) --> REG["SessionRegistry"]
        T(("GC root: thread http-1")) --> S2
        REG --> MAP["HashMap"] --> TAB["HashMap$Node[]"]
        TAB --> N1["Node #1"] --> S1["Session #1"] --> P1["byte[] #1"]
        TAB --> N2["Node #2"] --> S2["Session #2"] --> P2["byte[] #2"]
    end
    subgraph domtree["Dominator tree (who keeps whom alive)"]
        V(("super root")) --> dREG["SessionRegistry"]
        V --> dS2["Session #2"]
        V --> dT["Thread http-1"]
        dREG --> dMAP["HashMap"] --> dTAB["HashMap$Node[]"]
        dTAB --> dN1["Node #1"] --> dS1["Session #1"] --> dP1["byte[] #1"]
        dTAB --> dN2["Node #2"]
        dS2 --> dP2["byte[] #2"]
    end
```

| Object | Shallow size (model bytes) | Immediate dominator | Retained size |
|---|---|---|---|
| `SessionRegistry` | 16 | none (top level) | 10,232 |
| `HashMap` | 48 | `SessionRegistry` | 10,216 |
| `HashMap$Node[]` | 80 | `HashMap` | 10,168 |
| `Node #1` | 32 | `HashMap$Node[]` | 10,056 |
| `Session #1` | 24 | `Node #1` | 10,024 |
| `Node #2` | 32 | `HashMap$Node[]` | 32 |
| `Session #2` | 24 | none (top level) | 10,024 |
| `Thread http-1` | 120 | none (top level) | 120 |

Sizes are model numbers chosen to read easily; the dominators and retained sizes are what the lab computes from them [Lab: DominatorTreeTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/DominatorTreeTest.java). What to notice: the two `byte[]`s are the biggest objects (a histogram ranks them first), but each is kept alive by a 24-byte `Session`, and the registry at the top retains the memory of one session, not two, because the request thread also reaches `Session #2`: removing the registry would not free it. The leak suspect is the object that dominates the most memory, and it is rarely the class with the most instances or the most shallow bytes.

### How it actually works

**Leak or working set?** In Java, a memory leak is an application that "is unintentionally holding references to objects, which prevents the objects from being garbage collected"; the Troubleshooting Guide calls it "the Java language equivalent of a memory leak", and it warns that the message `Java heap space` "does not necessarily imply a memory leak", because a heap too small for the real working set produces it too [Doc: JDK 25 Troubleshooting Guide, Troubleshoot Memory Leaks](https://docs.oracle.com/en/java/javase/25/troubleshoot/troubleshooting-memory-leaks.html). The signal that separates the two is not how high memory goes but what is left *after* collections, over hours. A working set climbs during a traffic burst and falls back after a collection; a leak raises the floor. `MemoryPoolMXBean.getCollectionUsage()` returns exactly that floor: "the memory usage after the Java virtual machine most recently expended effort in recycling unused objects in this memory pool", without requesting a collection itself, while `getUsage()` returns the current fill level, garbage included [Doc: Java 25 API, MemoryPoolMXBean](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/MemoryPoolMXBean.html). The old generation is the pool to watch, because long-lived leaked objects end up there ([09 §2](09-jvm-garbage-collection.md#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections)). In the lab, a child that kept 1 MB of sessions per round of traffic showed the old generation's post-collection usage rising by more than half a megabyte every round for ten rounds (2.4 MB to 12.2 MB in a manual run, 2026-12-12), while the same traffic with a bounded window moved between about 2.4 and 4.6 MB with no upward trend; that is the test's invariant, and the bounded run's ups and downs are why one reading proves nothing [Lab: PostGcOccupancyTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/PostGcOccupancyTest.java). The same floor is in the GC log (the heap size after each full or mixed collection, [09 §8](09-jvm-garbage-collection.md#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)) and in `jstat -gcutil`'s `O` column after each `FGC` ([§5](#5-the-diagnostic-command-line-tools-jcmd-jstack-jmap-jstat-and-jinfo)).

**Capturing a dump on `OutOfMemoryError`.** `-XX:+HeapDumpOnOutOfMemoryError` writes a dump "by using the heap profiler (HPROF)" when the JVM throws `OutOfMemoryError`; it is off by default, and it "applies only to `OutOfMemoryError` exceptions caused by Java Heap exhaustion", not to one thrown from Java code or to other kinds of exhaustion such as native thread creation ([§9](#9-outofmemoryerror-kinds-and-what-each-one-means) covers the kinds) [Doc: java man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html). `-XX:HeapDumpPath` names the file or a directory; the default is `java_pid<pid>.hprof` in the working directory, and `%p` in the path is replaced by the process id [Doc: java man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html). Both flags are manageable, so they can be armed on a running JVM ([§5](#5-the-diagnostic-command-line-tools-jcmd-jstack-jmap-jstat-and-jinfo)). HotSpot's source adds details the man page leaves out: the dump happens only once per JVM, for the first thread that reports an `OutOfMemoryError`, and before any `-XX:OnOutOfMemoryError` command runs; it is written without a collection first; a directory gets the default name inside it; with `-XX:HeapDumpGzipLevel=1` to `9` the file is gzip-compressed and named `.hprof.gz`; and the file is opened with "create, fail if it exists" and owner-only permissions [Src: HotSpot jdk-25-ga, debug.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/utilities/debug.cpp) [Src: HotSpot jdk-25-ga, heapDumper.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/services/heapDumper.cpp) [Src: HotSpot jdk-25-ga, globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/globals.hpp) [Src: HotSpot jdk-25-ga, os.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/os.cpp). In the lab, a child that filled a 32 MB heap printed the lines shown under Code, left a file starting with the HPROF header, and still died of the error (exit code 1): the dump is evidence, not a recovery; a directory path produced `java_pid<pid>.hprof`, a gzip level produced `java_pid<pid>.hprof.gz` with the gzip magic bytes, the file's permissions were `rw-------`, and a fixed path where a file already existed printed `Unable to create <path>: File exists` and left the old file untouched [Lab: HeapDumpOnOomTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/HeapDumpOnOomTest.java). The same flag table has `HeapDumpBeforeFullGC` and `HeapDumpAfterFullGC` (with `FullGCHeapDumpLimit` to cap how many), for a leak that never reaches an `OutOfMemoryError` because full collections keep rescuing it [Src: HotSpot jdk-25-ga, globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/globals.hpp).

**Capturing a dump on demand.** `jcmd <pid> GC.heap_dump [options] <file>` "generates a HPROF format dump of the Java heap" and requests a full collection first unless `-all` is given, which dumps "all objects, including unreachable objects"; `-gz=<1..9>` compresses (1 is "the fastest" and recommended), `-overwrite` replaces an existing file, `-parallel=<n>` asks for that many writer threads ("might use fewer"), and `%p` in the file name becomes the PID [Doc: jcmd man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html). What it costs the running service (a safepoint for the whole walk, plus the full collection) is [§5](#5-the-diagnostic-command-line-tools-jcmd-jstack-jmap-jstat-and-jinfo)'s subject, with its Production scenario. From inside the JVM, `HotSpotDiagnosticMXBean.dumpHeap(outputFile, live)` writes the same format; `live=true` dumps "only live objects i.e. objects that are reachable from others", and the method throws `IOException` if the file already exists and `IllegalArgumentException` if the name does not end in `.hprof` [Doc: Java 25 API, HotSpotDiagnosticMXBean](https://docs.oracle.com/en/java/javase/25/docs/api/jdk.management/com/sun/management/HotSpotDiagnosticMXBean.html) (the JDK's implementation lifts the suffix check only when the system property `jdk.management.heapdump.allowAnyFileSuffix` is `true` [Src: JDK 25, HotSpotDiagnostic.java](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.management/share/classes/com/sun/management/internal/HotSpotDiagnostic.java)). In the lab, a child that kept 4 MB and had just dropped 16 MB of garbage wrote a 27.6 MB file with `live=false` and an 8.7 MB file with `live=true` (one manual run, 2026-12-12; the test asserts only that the difference exceeds 12 MB) [Lab: HeapDumpsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/HeapDumpsTest.java). A leak is reachable by definition, so the live dump contains it; `-all` and `live=false` only add garbage that makes the file bigger and the analysis noisier.

**What the file holds.** An HPROF file starts with the header `JAVA PROFILE 1.0.2` and then holds records: the classes, every object with its field values, every array with its contents, the stack traces of the threads, and one record per GC root with its kind: JNI global, JNI local, Java frame, native stack, system class, thread block, busy monitor, thread object [Src: HotSpot jdk-25-ga, heapDumper.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/services/heapDumper.cpp). Two consequences follow. The file is about as big as the heap content it describes: the lab's 32 MB heap, full at the moment of the error, produced a 33.8 MB dump (one manual run, 2026-12-12) [Lab: HeapDumpOnOomTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/HeapDumpOnOomTest.java). And because field values and array contents are in it, every string and byte array of the process is readable from it (the **Security:** item below).

**Shallow size, retained size and dominators.** A heap analyser parses the dump into an object graph and computes, for each object, its *shallow size* (the memory consumed by that one object) and its *retained set*: "the set of objects which would be removed by GC when X is garbage collected"; the *retained size* is the sum of the shallow sizes of that set, "memory kept alive by X" [Doc: Eclipse MAT, Shallow vs. Retained Heap](https://github.com/eclipse-mat/mat/blob/master/plugins/org.eclipse.mat.ui.help/concepts/shallowretainedheap.html). Computing a retained set object by object would mean one reachability search per object; the dominator tree gives all of them at once, because "the objects belonging to the sub-tree of x (i.e. the objects dominated by x) represent the retained set of x" [Doc: Eclipse MAT, Dominator Tree](https://github.com/eclipse-mat/mat/blob/master/plugins/org.eclipse.mat.ui.help/concepts/dominatortree.html). The tree is computed from a single start node, so an analyser adds a virtual root above all the GC roots; an object reachable from two GC roots is then dominated only by that virtual root and sits at the top level, which is why `Session #2` above has no dominator. The lab's model computes the tree iteratively (walk the objects in reverse postorder, the order in which a depth-first search would finish them, read backwards; give each object the nearest common dominator of its predecessors; repeat until nothing changes), and checks it against the definition itself on every pair of objects: X dominates Y exactly when removing X leaves Y unreachable from the roots [Lab: DominatorTreeTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/DominatorTreeTest.java). Only strong references count. An object reached only through a weak reference is not kept alive by it ([09 §7](09-jvm-garbage-collection.md#7-reference-types-cleaner-and-the-end-of-finalization)): in the model it is unreachable and retains nothing, and in a real analyser the *path to GC roots* query takes an `-excludes` argument so that "paths through Weak or Soft Reference referents" are ignored [Doc: Eclipse MAT, Path to GC Roots](https://github.com/eclipse-mat/mat/blob/master/plugins/org.eclipse.mat.ui.help/reference/inspections/path_to_gc_roots.html) [Lab: DominatorTreeTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/DominatorTreeTest.java).

**From the tree to the culprit.** Eclipse Memory Analyzer (MAT, a separate Eclipse project, the usual tool for HPROF files) describes the method in four steps: get an overview, find the big memory chunks, inspect their content, and if a chunk is too big, find who keeps it alive [Doc: Eclipse MAT, Finding Memory Leak](https://github.com/eclipse-mat/mat/blob/master/plugins/org.eclipse.mat.ui.help/reference/findingmemoryleak.html). Its Leak Suspects report automates it: it starts from the top of the dominator tree, flags any item that retains "a significant amount of memory (default is 10%)", groups many small objects of one class as a second kind of suspect, and inside a suspect looks for an *accumulation point*, "an object with a big difference between the retained size of itself and the largest retained size of a child object", which is where many small objects pile up under one owner (a map's table, a list's array) [Doc: Eclipse MAT, Running Leak Suspect Report](https://github.com/eclipse-mat/mat/blob/master/plugins/org.eclipse.mat.ui.help/tasks/runningleaksuspectreport.html). The path to GC roots of that accumulation point then names the field that holds it: in the model, `SessionRegistry` → `HashMap` → `HashMap$Node[]` → `Node #1` → `Session #1` → `byte[] #1` [Lab: DominatorTreeTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/DominatorTreeTest.java). The same concepts exist in any analyser (VisualVM, a separate open-source tool, reads HPROF files too [Doc: VisualVM README](https://github.com/oracle/visualvm/blob/master/README.md)); this guide teaches the concepts and leaves each tool's buttons to its documentation.

**Comparing over time.** A single dump shows what is big, not what grows. Object ids in a dump "are just the addresses at which the objects are located", and a collector moves objects, so two dumps cannot be compared object by object; MAT compares aggregates instead, such as class histograms and retained sets [Doc: Eclipse MAT, Comparing Objects](https://github.com/eclipse-mat/mat/blob/master/plugins/org.eclipse.mat.ui.help/tasks/comparingdata.html). The cheapest aggregate is a class histogram, and two of them taken some time apart, under traffic, show which classes grow ([§5](#5-the-diagnostic-command-line-tools-jcmd-jstack-jmap-jstat-and-jinfo) shows how to read one). In the lab, a service that leaked 20,000 cache entries between two `GC.class_histogram` runs showed its entry class grown by exactly 20,000 instances and `HashMap$Node` by at least as many, while `[B` stayed the first row by bytes [Lab: HistogramGrowthTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/HistogramGrowthTest.java). The class to chase is the one that grows in step with traffic and belongs to the application (`CachedQuote` here); its dominator in a heap dump is the owner to fix. JDK Flight Recorder offers a lighter third route: its `jdk.OldObjectSample` event samples objects that survive, with "the time of allocation, the allocation stack trace, and the path back to the GC root" [Doc: JDK 25 Troubleshooting Guide, Troubleshoot Memory Leaks](https://docs.oracle.com/en/java/javase/25/troubleshoot/troubleshooting-memory-leaks.html) ([§6](#6-profiling-with-jdk-flight-recorder-and-mission-control) shows how to record it).

**The usual culprits.** A leak is always a live reference from something long-lived, so the culprits are the long-lived holders: a static map or an unbounded cache that only ever adds; listeners and callbacks registered and never removed ([Q01.26](01-java-oop-fundamentals.md#q01-26)); a `WeakHashMap` whose values refer back to their keys, so the weak keys never become unreachable ([Q04.18](04-java-collections-internals.md#q04-18)); `ThreadLocal` values left on pooled threads that never die ([11 § 11](11-concurrency-threads-and-jmm.md#11-threadlocal-per-thread-state-leaks-in-pools-and-inheritablethreadlocal)); class loaders kept alive by one stray reference after a redeploy, which also fills Metaspace ([Q08.18](08-jvm-memory-and-class-loading.md#q08-18)); HTTP sessions or per-request state stored in a long-lived structure with no expiry; and objects registered somewhere when a resource is opened and removed only by a `close()` that is never called. Interned strings are not a culprit on their own: in the lab, a string interned for the first time and then referenced only weakly was cleared by a collection, so the string pool did not keep it alive [Lab: InternedStringTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/InternedStringTest.java). Garbage collection cannot help with any of them, because each one is reachable ([Q09.02](09-jvm-garbage-collection.md#q09-02)): a nightly restart resets the heap and the leak starts again from zero, and a bigger heap moves the `OutOfMemoryError` from day four to day eight, with a longer full collection before it.

### Code

**Arming the dump before the incident.** The approach: decide the dump policy in the launch command, so that the dump is written at the one moment the process is dying anyway, to storage that outlives the container. Steps: (1) turn on `HeapDumpOnOutOfMemoryError`; (2) point `HeapDumpPath` at a directory on a mounted volume, so each process gets its own `java_pid<pid>` name; (3) compress, because the file is about the size of the heap.

```bash
# Launch flags (the volume is mounted at /dumps; one file per process: java_pid<pid>.hprof.gz)
java -XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=/dumps -XX:HeapDumpGzipLevel=1 -jar order-service.jar
```

Flags: [Doc: java man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html) [Src: HotSpot jdk-25-ga, globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/globals.hpp). What the lab's child printed when its 32 MB heap ran out, with `-XX:HeapDumpPath` set to a directory (2026-12-12; the scratch path shortened):

```text
java.lang.OutOfMemoryError: Java heap space
Dumping heap to /tmp/…/d/java_pid2710.hprof ...
Heap dump file created [33786744 bytes in 0.033 secs]
Exception in thread "main" java.lang.OutOfMemoryError: Java heap space
	at dev.interview.jvm.m10.s08.HeapFiller.main(HeapFiller.java:16)
```

The first three lines come from the JVM, before the error reaches any Java code; the last two are the ordinary uncaught-exception report of the thread that died [Src: HotSpot jdk-25-ga, debug.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/utilities/debug.cpp) [Lab: HeapDumpOnOomTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/HeapDumpOnOomTest.java). They go to the JVM's standard output, so in a container they are in the container log: search for `Dumping heap to` to find out whether, and where, a dump was written.

**A dump from inside the process.** The approach: wrap `HotSpotDiagnosticMXBean.dumpHeap` so that the two ways it refuses to work cannot happen. Steps: (1) get the platform MXBean once; (2) build a name that is unique (prefix, pid, timestamp), because an existing file is an `IOException`; (3) end it in `.hprof`, because any other suffix is an `IllegalArgumentException`; (4) choose `live` deliberately (`true` for leak analysis).

```java
package dev.interview.jvm.m10.s08;

import com.sun.management.HotSpotDiagnosticMXBean;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Path;

// Takes a heap dump of the running JVM from inside it, the way an admin endpoint or a watchdog would. The file name
// is unique (pid and timestamp) because dumpHeap refuses an existing file, and it ends in ".hprof" because dumpHeap
// refuses any other suffix. live=true runs a full collection first and writes only reachable objects; live=false
// writes everything still in the heap, garbage included. The dump is written by the JVM itself, into its own file
// system, and every application thread waits while it runs.
public final class HeapDumps {

    private static final HotSpotDiagnosticMXBean DIAGNOSTIC =
            ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class);

    private HeapDumps() {}

    public static Path dump(Path directory, String prefix, boolean live) throws IOException {
        long pid = ProcessHandle.current().pid();
        Path file = directory.resolve("%s-%d-%d.hprof".formatted(prefix, pid, System.currentTimeMillis()));
        DIAGNOSTIC.dumpHeap(file.toString(), live);
        return file;
    }
}
```
<sub>Source: [labs/jvm/src/main/java/dev/interview/jvm/m10/s08/HeapDumps.java](../labs/jvm/src/main/java/dev/interview/jvm/m10/s08/HeapDumps.java)</sub>

Tests: [Lab: HeapDumpsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/HeapDumpsTest.java) (the live and full dumps, the suffix rule). An HTTP endpoint built on this is an operations endpoint with the powers described in the **Security:** item below; for a Spring Boot service the existing one and its exposure rules are [21](21-spring-boot-actuator-and-operations.md)'s subject.

**The leak signal as a number.** The approach: read the old generation's usage after its last collection, the floor of the saw-tooth, and leave trend detection to the metrics system. Steps: (1) list the heap memory pools; (2) pick the old generation by name, since each collector names it differently; (3) read `getCollectionUsage()`, which is `null` for a pool that does not support it.

```java
package dev.interview.jvm.m10.s08;

import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.lang.management.MemoryUsage;
import java.util.Objects;
import java.util.OptionalLong;

// The leak signal: how much of the old generation was still in use right after the last collection of that pool.
// MemoryPoolMXBean.getCollectionUsage() is that number (getUsage() is the current fill level, garbage included, which
// rises and falls with every allocation burst). Old-generation pool names depend on the collector: "Tenured Gen"
// (Serial), "PS Old Gen" (Parallel), "G1 Old Gen" (G1), "ZGC Old Generation" (ZGC).
public final class PostGcOccupancy {

    private PostGcOccupancy() {}

    public static OptionalLong oldGenUsedAfterLastCollection() {
        return ManagementFactory.getMemoryPoolMXBeans().stream()
                .filter(pool -> pool.getType() == MemoryType.HEAP)
                .filter(PostGcOccupancy::isOldGeneration)
                .map(MemoryPoolMXBean::getCollectionUsage)
                .filter(Objects::nonNull)
                .mapToLong(MemoryUsage::getUsed)
                .findFirst();
    }

    private static boolean isOldGeneration(MemoryPoolMXBean pool) {
        String name = pool.getName();
        return name.contains("Old") || name.contains("Tenured");
    }
}
```
<sub>Source: [labs/jvm/src/main/java/dev/interview/jvm/m10/s08/PostGcOccupancy.java](../labs/jvm/src/main/java/dev/interview/jvm/m10/s08/PostGcOccupancy.java)</sub>

Tests: [Lab: PostGcOccupancyTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/PostGcOccupancyTest.java) (rising with a leak, no trend with a bounded working set; the old-generation pool is found and reports a collection usage under Serial, Parallel, G1 and ZGC). In a real service a metrics library publishes these numbers and the alert is on their trend over hours ([44](44-observability-logging-metrics-slos.md)).

**How an analyser computes retained sizes.** The approach: build the dominator tree from the roots, then add shallow sizes up the tree. Steps: (1) order the reachable objects in reverse postorder from a virtual root that points at every GC root; (2) for each object, take the nearest common dominator of its predecessors that already have one ("intersect" walks two fingers up the current tree until they meet), and repeat the pass until nothing changes; (3) walk the order backwards, adding each object's retained size to its immediate dominator's, since a child always comes after its dominator. The excerpt is the core of the lab's model:

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m10/s08/DominatorTree.java
    private int[] immediateDominators(List<List<Integer>> predecessors) {
        int[] result = new int[superRoot + 1];
        Arrays.fill(result, UNDEFINED);
        result[superRoot] = superRoot;
        boolean changed = true;
        while (changed) {
            changed = false;
            for (int i = 1; i < order.length; i++) {
                int node = order[i];
                int candidate = meetOfProcessed(predecessors.get(node), result);
                if (result[node] != candidate) {
                    result[node] = candidate;
                    changed = true;
                }
            }
        }
        return result;
    }

    // The nearest common dominator of every predecessor that already has one.
    private int meetOfProcessed(List<Integer> predecessors, int[] dominators) {
        int meet = UNDEFINED;
        for (int predecessor : predecessors) {
            if (dominators[predecessor] != UNDEFINED) {
                meet = meet == UNDEFINED ? predecessor : intersect(predecessor, meet, dominators);
            }
        }
        return meet;
    }

    // Walks both fingers up the current tree until they meet; a later position in reverse postorder is deeper.
    private int intersect(int first, int second, int[] dominators) {
        int a = first;
        int b = second;
        while (a != b) {
            while (position[a] > position[b]) {
                a = dominators[a];
            }
            while (position[b] > position[a]) {
                b = dominators[b];
            }
        }
        return a;
    }

    // Children come after their immediate dominator in reverse postorder, so one backward pass adds each subtree up.
    private long[] retainedSizes() {
        long[] result = new long[superRoot + 1];
        for (int i = order.length - 1; i > 0; i--) {
            int node = order[i];
            result[node] += graph.shallowSize(node);
            result[idom[node]] += result[node];
        }
        return result;
    }
```

Tests: [Lab: DominatorTreeTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/DominatorTreeTest.java) (the table in Mental model, the weak-reference case, and the check against the definition on every pair). Real analysers use faster algorithms and index files on disk for millions of objects; the tree they produce is the same by definition.

**Two histograms around the traffic.** The cheap first step of a leak hunt, before any dump: one histogram, some traffic, another histogram, then compare the rows by class name.

```bash
jcmd <pid> GC.class_histogram > histo-1.txt     # full GC + heap walk at a safepoint (§5)
# ... minutes to hours of normal traffic ...
jcmd <pid> GC.class_histogram > histo-2.txt
```

The top rows of the second histogram in a manual run of the lab's leaking service, after 20,000 requests (2026-12-12; the first histogram's top row was `[B` with 8,753 instances):

```text
 num     #instances         #bytes  class name (module)
-------------------------------------------------------
   1:         28792        5832088  [B (java.base@25.0.5.1)
   2:         21015         672480  java.util.HashMap$Node (java.base@25.0.5.1)
   3:         20128         483072  java.lang.Long (java.base@25.0.5.1)
   4:         20000         480000  dev.interview.jvm.m10.s08.GrowingRegistry$CachedQuote
```

`[B` is first by bytes and says nothing; the map's nodes and the boxed `Long` keys grew with it; the application class that grew by exactly the number of requests, `CachedQuote`, is the lead, and a heap dump's dominator tree then shows who holds the map [Lab: HistogramGrowthTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/HistogramGrowthTest.java). Exercise [10.3](#ex10-3) builds the comparison as code.

### Failure modes and operations

- **The dump is written to a disk that disappears.** `HeapDumpPath` defaults to the working directory [Doc: java man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html); in a container that is usually the container's own writable layer, which is gone when the orchestrator replaces the container after the crash. The dump was written, and nobody can read it. Point the path at a mounted volume, and copy dumps off it before the next incident fills it (the volume mechanics are [49](49-containers-kubernetes-and-aws.md)'s).
- **The dump does not fit.** The file is about the size of the heap content: the lab's full 32 MB heap gave a 33.8 MB file [Lab: HeapDumpOnOomTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/HeapDumpOnOomTest.java). A 30 GB heap dumping into a container file system with a 2 GB limit fails part-way, or fills the node's disk and gets the pod evicted, as in [§5](#5-the-diagnostic-command-line-tools-jcmd-jstack-jmap-jstat-and-jinfo)'s Production scenario. Size the volume for the maximum heap, and use `HeapDumpGzipLevel` or `-gz`.
- **The dump is lost silently.** A `HeapDumpPath` whose directory does not exist, or a fixed file name that already exists from an earlier crash (HotSpot never overwrites on `OutOfMemoryError`), produces one line, `Unable to create <path>: <reason>`, in the JVM's output, and the process dies as it would have anyway [Lab: HeapDumpOnOomTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/HeapDumpOnOomTest.java) [Src: HotSpot jdk-25-ga, heapDumper.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/services/heapDumper.cpp). Use a directory (one `java_pid<pid>.hprof` per process) or a `%p` in the name, and test the policy once by forcing an `OutOfMemoryError` in a staging environment.
- **Only the first `OutOfMemoryError` dumps.** The JVM dumps once per process lifetime [Src: HotSpot jdk-25-ga, debug.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/utilities/debug.cpp). A service that catches the error and keeps running (an anti-pattern, [06 §4](06-java-exceptions-strings-io.md#4-custom-exceptions-the-cost-of-stack-traces-and-the-jvms-errors)) produces no dump for its second, real failure; [§9](#9-outofmemoryerror-kinds-and-what-each-one-means) covers `-XX:+ExitOnOutOfMemoryError`, which ends that half-alive state.
- **The dump stops the service.** An on-demand dump is a stop-the-world heap walk whose length grows with the live heap; under traffic it shows as a latency spike and failed health checks ([§5](#5-the-diagnostic-command-line-tools-jcmd-jstack-jmap-jstat-and-jinfo), with its Production scenario). Drain the instance first, or take histograms instead, which stop the service for a walk but write kilobytes instead of the heap.
- **The analysis machine is too small.** MAT's documentation estimates the memory to parse a dump and build the dominator tree at about 28.25 bytes per object plus about 1,000 bytes per class plus the parser's own space, and advises parsing big dumps from the command line on a bigger machine, then opening the parsed indexes elsewhere [Doc: Eclipse MAT, Memory Analyzer Configuration](https://github.com/eclipse-mat/mat/blob/master/plugins/org.eclipse.mat.ui.help/tasks/configure_mat.html). The cost follows the object count, not the file size: by that estimate, 300 million objects need about 8.5 GB of heap for the analyser alone, whatever the laptop has.
- **One reading taken for a trend.** Post-collection occupancy moves up and down even without a leak, as surviving objects are compacted into the old generation at different moments: in the lab's bounded run it moved between about 2.4 and 4.6 MB from round to round [Lab: PostGcOccupancyTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/PostGcOccupancyTest.java). Alert on a trend over hours, after the same kind of collection, never on one value.
- **Configuration, observability and deployment.** Configuration: `HeapDumpOnOutOfMemoryError`, `HeapDumpPath` and `HeapDumpGzipLevel` are manageable [Src: HotSpot jdk-25-ga, globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/globals.hpp), so a forgotten policy can be armed on a running JVM with `jcmd VM.set_flag` ([§5](#5-the-diagnostic-command-line-tools-jcmd-jstack-jmap-jstat-and-jinfo)), but the launch command is where it belongs ([Q10.19](#q10-19)). Observability: the post-collection old-generation usage per instance, as a metric with a trend alert; the `Dumping heap to` line in the logs. Deployment: a dump is only useful from the same build as the running code, so keep the build id with the dump; and a restart, a rollout or an autoscaler that replaces a leaking instance before anyone captures evidence resets the clock without removing the leak.

> [!NOTE]
> **Version notes.** Java 8 and 11: `jcmd GC.heap_dump` takes only `-all` and a file name, with no compression option [Src: HotSpot jdk8u, diagnosticCommand.cpp](https://github.com/openjdk/jdk8u/blob/master/hotspot/src/share/vm/services/diagnosticCommand.cpp) [Src: HotSpot jdk-11-ga, diagnosticCommand.cpp](https://github.com/openjdk/jdk/blob/jdk-11-ga/src/hotspot/share/services/diagnosticCommand.cpp). Java 17: `GC.heap_dump -gz=<level>` (added in JDK 15) [Src: HotSpot jdk-15-ga, diagnosticCommand.cpp](https://github.com/openjdk/jdk/blob/jdk-15-ga/src/hotspot/share/services/diagnosticCommand.cpp), and `-XX:HeapDumpGzipLevel` for dumps written on `OutOfMemoryError` [Src: HotSpot jdk-17-ga, globals.hpp](https://github.com/openjdk/jdk/blob/jdk-17-ga/src/hotspot/share/runtime/globals.hpp). Java 21: `-overwrite` (added in JDK 18) [Src: HotSpot jdk-18-ga, diagnosticCommand.cpp](https://github.com/openjdk/jdk/blob/jdk-18-ga/src/hotspot/share/services/diagnosticCommand.cpp). Java 25 (default): `-parallel=<n>` (added in JDK 22) [Src: HotSpot jdk-22-ga, diagnosticCommand.cpp](https://github.com/openjdk/jdk/blob/jdk-22-ga/src/hotspot/share/services/diagnosticCommand.cpp), and the man page documents `%p` in the file name [Doc: jcmd man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html); `jhsdb jmap` (Java 9) is the dump route for a JVM that cannot answer `jcmd` ([§5](#5-the-diagnostic-command-line-tools-jcmd-jstack-jmap-jstat-and-jinfo)).

### Best practices and anti-patterns

- Do set `-XX:+HeapDumpOnOutOfMemoryError` with a `HeapDumpPath` directory on a mounted volume in every production launch command, because the moment of the error is the one moment a dump costs nothing extra (the process is dying) and the evidence it holds is gone after the restart [Doc: java man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html) [Lab: HeapDumpOnOomTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/HeapDumpOnOomTest.java).
- Do decide "leak or not" from the post-collection old-generation trend over hours, because a high current usage is normal between collections and a single post-collection value moves with compaction [Doc: Java 25 API, MemoryPoolMXBean](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/MemoryPoolMXBean.html) [Lab: PostGcOccupancyTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/PostGcOccupancyTest.java).
- Do start with two class histograms under traffic, and take a dump only when they point at an application class, because histograms cost a heap walk and a few kilobytes, a dump costs the same walk plus a file the size of the heap [Lab: HistogramGrowthTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/HistogramGrowthTest.java) [Lab: HeapDumpOnOomTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/HeapDumpOnOomTest.java).
- Do dump live objects for leak analysis (the `GC.heap_dump` default, `dumpHeap(file, true)`), because a leak is reachable by definition and garbage only adds size and noise [Doc: jcmd man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html) [Lab: HeapDumpsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/HeapDumpsTest.java).
- Do read the dominator tree and the accumulation point before the histogram view, because shallow sizes rank the `byte[]`s first while retained sizes rank their owner first [Doc: Eclipse MAT, Running Leak Suspect Report](https://github.com/eclipse-mat/mat/blob/master/plugins/org.eclipse.mat.ui.help/tasks/runningleaksuspectreport.html) [Lab: DominatorTreeTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/DominatorTreeTest.java).
- Do exclude weak and soft references when you ask for a path to GC roots, because they do not keep the object alive and a path through them is a false lead [Doc: Eclipse MAT, Path to GC Roots](https://github.com/eclipse-mat/mat/blob/master/plugins/org.eclipse.mat.ui.help/reference/inspections/path_to_gc_roots.html).
- Do bound every long-lived collection (a maximum size, an expiry, removal on close), because the culprits above are all "add without remove", and a bound turns a leak into a working set you can size.
- **Security:** treat a heap dump as a copy of the production data the process held, because it contains every live object's fields and array contents: passwords and tokens in strings and `char[]`s, session data, personal data from requests, decrypted values, keys held in memory [Src: HotSpot jdk-25-ga, heapDumper.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/services/heapDumper.cpp). The JVM creates the file readable only by its own user [Lab: HeapDumpOnOomTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/HeapDumpOnOomTest.java); keep it that way: store dumps in access-controlled storage, encrypt them in transit and at rest, delete them after the analysis, and never attach one to a ticket, a chat or a public bug report.
- Do not schedule restarts or raise `-Xmx` as the fix, because both keep the leaking reference and only change when the failure arrives; use them as a stopgap with a date while the hunt runs, never as the closing action of the incident.

### Misconceptions and traps

- *"The class with the most instances (or the most bytes) is the leak."* A histogram counts shallow bytes, so containers and arrays rank high in almost every histogram: in a manual run of the lab's leak, `byte[]`, `HashMap$Node` and the boxed `Long` keys took the first three places and the leaking class came fourth, and the test asserts that `[B` stays first [Lab: HistogramGrowthTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/HistogramGrowthTest.java). The leak is the owner that *retains* them, found through the dominator tree [Doc: Eclipse MAT, Shallow vs. Retained Heap](https://github.com/eclipse-mat/mat/blob/master/plugins/org.eclipse.mat.ui.help/concepts/shallowretainedheap.html). The myth comes from reading histograms as "who allocates", the question an allocation profile answers ([§6](#6-profiling-with-jdk-flight-recorder-and-mission-control)).
- *"A heap that grows is a leaking heap."* Usage between collections always grows, and a JVM may grow its committed heap up to `-Xmx` simply because it may ([09 §8](09-jvm-garbage-collection.md#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)). A leak is the *post-collection* floor rising over hours; a large working set is a high floor that stays level [Doc: JDK 25 Troubleshooting Guide, Troubleshoot Memory Leaks](https://docs.oracle.com/en/java/javase/25/troubleshoot/troubleshooting-memory-leaks.html) [Lab: PostGcOccupancyTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/PostGcOccupancyTest.java). The confusion comes from dashboards that plot used heap, a saw-tooth whose tops mean nothing.
- *"A live dump might miss the leak, so dump everything."* A live dump leaves out only unreachable objects, and a leaked object is reachable by definition (that is what makes it a leak); `-all` adds the garbage, which in one manual lab run made the file three times larger [Doc: Java 25 API, HotSpotDiagnosticMXBean](https://docs.oracle.com/en/java/javase/25/docs/api/jdk.management/com/sun/management/HotSpotDiagnosticMXBean.html) [Lab: HeapDumpsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/HeapDumpsTest.java). The worry comes from C and C++, where a leak is memory nobody can reach any more, the opposite of Java's.
- *"Restarting nightly fixes the leak."* It resets the heap; the reference that leaks is still in the code, so the floor starts rising again from zero, and a traffic peak or a missed restart brings the `OutOfMemoryError` back, now at an unplanned hour. The belief survives because the graph looks healthy after every restart, which is also exactly how it looked during the first three days.
- *"Interned strings leak, because the string pool is permanent."* In HotSpot 25 a string interned for the first time and then referenced only weakly was collected in the lab [Lab: InternedStringTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/InternedStringTest.java); interning pins nothing by itself, and what keeps interned strings alive is the same as for any object, a live reference. The myth dates from JVMs up to Java 6, which kept interned strings in the fixed-size permanent generation; Java 7 moved them to the main heap [Doc: JDK 7 release notes](https://www.oracle.com/java/technologies/javase/jdk7-relnotes.html) ([06 §6](06-java-exceptions-strings-io.md#6-strings-the-pool-compact-strings-concatenation-and-the-string-api)).

Questions that drill this section: [Q10.19](#q10-19), [Q10.20](#q10-20), [Q10.21](#q10-21), [Q10.22](#q10-22); the exercise is [Exercise 10.3](#ex10-3); the multi-day leak drill of the playbook is [§11](#11-a-troubleshooting-playbook-cpu-spikes-slow-leaks-and-peak-hour-oom).

## 9. `OutOfMemoryError` kinds and what each one means
<!-- ledger: architect-md-04-16, honeywell-optum-md-01-81, architect-md-04-17, architect-md-04-18, architect-md-04-19, architect-md-04-20, architect-md-04-22 -->
### The problem it solves

Three teams in one company page their on-call engineers on the same night, each with `java.lang.OutOfMemoryError` in the logs. The first runs a reporting service whose heap really is full: one export builds a 2 GB list in memory. The second runs a plugin host that creates new classes for every tenant and never unloads them. The third runs an API gateway whose heap graph sits at 40% while the errors keep coming. All three raise `-Xmx`. The first team is helped for a while. The second is not helped at all, because class metadata does not live in the heap. The third makes things worse: the container's memory limit has not changed, so a bigger heap leaves less room for everything else the process needs.

The class name is the same in the three logs, and the cause is not. `OutOfMemoryError` means "an allocation in *one* of the JVM's memory areas failed", and the JVM has several areas, each with its own limit ([08 §1](08-jvm-memory-and-class-loading.md#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory)). The first thing to read is therefore not the heap graph but the rest of the line: the message after the colon names the area that ran out [Src: HotSpot jdk-25-ga, universe.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/memory/universe.cpp). The second is how the process ended: exit code, a `Terminating due to` line, or no ending at all. This section teaches each message, the area behind it, the first evidence to collect, the flags that turn an error into a clean restart, and the two kinds those flags never see. [Q10.23](#q10-23) drills the kinds, and [Q10.24](#q10-24) is the output question.

### Mental model

Think of the JVM as a kitchen with separate stores: the main pantry (the Java heap), a shelf of recipe cards (Metaspace, the class metadata), a cold room for ingredients bought outside the pantry's budget (direct buffers), and a rota of cooks, each needing a workstation (threads and their stacks). "Out of stock" on a ticket tells you nothing until you know *which* store is empty, and buying a bigger pantry does not add recipe cards, cold-room space or workstations. Worse, when the whole building has a fixed floor area (a container memory limit), every square metre given to the pantry is taken from the others.

The message is the store's label. The decision tree below starts from what you actually see, a process that died or misbehaves, and ends at the first piece of evidence to collect:

```mermaid
flowchart TD
    A["Process died or misbehaves"] --> B{"OutOfMemoryError<br/>in the log?"}
    B -- "no" --> K{"Exit code 137 /<br/>OOMKilled?"}
    K -- "yes" --> K1["Kernel killed it: resident memory over the<br/>container limit (§10)"]
    K -- "no" --> K2["Not an OOM: thread dump,<br/>CPU and GC evidence (§11)"]
    B -- "yes" --> C{"Message after the colon"}
    C -- "Java heap space /<br/>GC overhead limit exceeded" --> H["Heap: post-GC trend, histograms,<br/>heap dump (§8)"]
    C -- "Metaspace /<br/>Compressed class space" --> M["Class metadata: loaded vs unloaded<br/>classes, class loaders (08)"]
    C -- "Cannot reserve … bytes of<br/>direct buffer memory" --> D["Direct buffers: the 'direct' buffer pool,<br/>the limit printed in the message"]
    C -- "unable to create<br/>native thread" --> T["Threads: thread count,<br/>process and container limits"]
    C -- "Requested array size<br/>exceeds VM limit" --> R["One oversized array: the stack trace<br/>names the allocation"]
```

| Message (HotSpot 25, JDK 25) | What ran out | Typical causes | First evidence | What does not help |
|---|---|---|---|---|
| `Java heap space` | the Java heap (`-Xmx`) | a leak; a working set bigger than the heap; one request that loads too much | post-collection old-generation trend, histograms, the heap dump ([§8](#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)) | a bigger heap for a leak: it only moves the date |
| `GC overhead limit exceeded` | the heap again, detected early (Parallel collector only) | a live set close to the heap size | the same as `Java heap space`; the GC log's full collections | `-XX:-UseGCOverheadLimit`: the JVM then limps on until `Java heap space` |
| `Metaspace` | class metadata (`-XX:MaxMetaspaceSize`, unlimited by default) | class-loader leaks on redeploy; classes generated without bound | class load and unload counts, the `Metaspace` pool ([08 §1](08-jvm-memory-and-class-loading.md#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory)) | a bigger heap: Metaspace is native memory |
| `Compressed class space` | the class-structure region (`-XX:CompressedClassSpaceSize`, 1 GiB by default) | very many classes | the same as `Metaspace` | a bigger heap |
| `Cannot reserve N bytes of direct buffer memory (allocated: A, limit: L)` | direct buffers (`-XX:MaxDirectMemorySize`, by default equal to the maximum heap) | buffers that pile up faster than they are released | the `direct` buffer pool's count and bytes; the limit `L` in the message | the `-XX:…OnOutOfMemoryError` flags: they never fire for it |
| `unable to create native thread: possibly out of memory or process/resource limits reached` | an operating-system thread | too many threads; a process or container limit on tasks; no memory for a new stack | the live thread count, a thread dump ([§7](#7-thread-dumps-states-deadlocks-and-contention)), the `[os,thread]` warning lines | a bigger heap, which leaves less memory for stacks; the `-XX:…OnOutOfMemoryError` flags |
| `Requested array size exceeds VM limit` | nothing: the request itself is impossible | a length computed from corrupt or untrusted input | the stack trace | a bigger heap: the limit is on the length, not the memory |

Every row is verified in How it actually works below, with the test that produced each message. What to notice: the message names the pool that ran out, and only `Java heap space` (and its early form, `GC overhead limit exceeded`) is answered by heap evidence. For the other five, a heap dump and a bigger `-Xmx` look at the wrong store.

### How it actually works

**What the specification promises.** The JVMS ties `OutOfMemoryError` to its run-time data areas, one condition per area: the heap ("if a computation requires more heap than can be made available by the automatic storage management system"), the method area and the run-time constant pool built in it, and the Java and native method stacks, both when a stack cannot grow and when "insufficient memory can be made available to create the initial … stack for a new thread" [Doc: JVMS 25 §2.5.3](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5.3) [Doc: JVMS 25 §2.5.4](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5.4) [Doc: JVMS 25 §2.5.5](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5.5) [Doc: JVMS 25 §2.5.2](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5.2) [Doc: JVMS 25 §2.5.6](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5.6). It says nothing about messages, limits or flags. Those are HotSpot's, and so is everything below; a stack that cannot grow is the other error, `StackOverflowError`, which is not an `OutOfMemoryError` at all ([06 §4](06-java-exceptions-strings-io.md#4-custom-exceptions-the-cost-of-stack-traces-and-the-jvms-errors)).

**Seven messages, two origins.** HotSpot preallocates its `OutOfMemoryError` objects with the messages `Java heap space`, `Metaspace`, `Compressed class space`, `Requested array size exceeds VM limit` and `GC overhead limit exceeded`, so that it can throw one even when nothing can be allocated [Src: HotSpot jdk-25-ga, universe.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/memory/universe.cpp). Two more come from elsewhere: a thread that cannot be started gets `unable to create native thread: possibly out of memory or process/resource limits reached` from HotSpot's thread-start code [Src: HotSpot jdk-25-ga, jvm.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/prims/jvm.cpp) [Src: HotSpot jdk-25-ga, os.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/os.hpp), and a direct buffer that does not fit is refused by plain Java code in `java.nio.Bits`, which throws `new OutOfMemoryError("Cannot reserve " + size + " bytes of direct buffer memory (allocated: " + … + ", limit: " + … + ")")` [Src: JDK 25, java.nio.Bits](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/nio/Bits.java). The lab provokes six of the seven, each in its own child JVM with a small limit, and asserts the exact line each one ends with [Lab: OomMessagesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/OomMessagesTest.java); the lab's `OomKind` turns a message, in today's or an older wording, into the area and the rows of the table above [Lab: OomKindTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/OomKindTest.java). The origin matters more than it looks, as the flags below show.

**`Java heap space`.** An allocation in the heap failed after the collector did what it could. HotSpot's allocator chooses between this message and `GC overhead limit exceeded` at the moment of failure [Src: HotSpot jdk-25-ga, memAllocator.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/memAllocator.cpp). One request larger than the whole heap fails at once: the lab's child asked for a 32 MB array under `-Xmx16m` [Lab: OomMessagesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/OomMessagesTest.java). The common case is slower: the heap fills, and then the failure can hit *any* thread at *any* allocation, not the one that filled it. In the lab, a child that kept 64 KB blocks until its 16 MB heap was full did not even get its stack trace printed; the only line was `Exception: java.lang.OutOfMemoryError thrown from the UncaughtExceptionHandler in thread "main"`, because printing the report needed memory too, and HotSpot falls back to that line when the uncaught-exception handler itself throws [Lab: OomMessagesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/OomMessagesTest.java) [Src: HotSpot jdk-25-ga, javaThread.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/javaThread.cpp). A leak or a working set too large for the heap are the two usual causes, and telling them apart is [§8](#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)'s subject.

**`GC overhead limit exceeded`.** With `-XX:+UseGCOverheadLimit`, on by default, "the parallel GC will throw an `OutOfMemoryError` if more than 98% of the total time is spent on garbage collection and less than 2% of the heap is recovered" [Doc: java man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html). In HotSpot 25 only the Parallel collector runs the check, and it fires only after five consecutive full collections that meet both conditions (`GCTimeLimit` 98, `GCHeapFreeLimit` 2, and a developer-only `GCOverheadLimitThreshold` of 5) [Src: HotSpot jdk-25-ga, gc_globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/gc_globals.hpp) [Src: HotSpot jdk-25-ga, gcOverheadChecker.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/gcOverheadChecker.cpp) [Src: HotSpot jdk-25-ga, psParallelCompact.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/parallel/psParallelCompact.cpp); explicit `System.gc()` collections do not count, and `-XX:GCTimeLimit=100` switches the check off [Src: HotSpot jdk-25-ga, gcOverheadChecker.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/gcOverheadChecker.cpp) [Src: HotSpot jdk-25-ga, gcArguments.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/gcArguments.cpp). G1 (the usual default), Serial, ZGC and Shenandoah never produce this message; they collect on until an allocation fails with `Java heap space` ([09 §1](09-jvm-garbage-collection.md#1-reachability-gc-roots-and-what-a-collector-guarantees) has the details). So the message does not mean "the GC is slow": it means the live data nearly fills the heap, which is the same diagnosis as `Java heap space`, delivered before the last byte runs out. No test provokes it: in manual probes under Parallel (2026-12-13) a child either failed with `Java heap space` first or was still collecting when its 60-second timeout ended, so the claims here rest on the source.

**`Metaspace` and `Compressed class space`.** Class metadata lives in native memory, not the heap, and `-XX:MaxMetaspaceSize` is unlimited "by default" [Doc: java man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html); when an allocation fails, HotSpot checks whether the compressed class space (where the class structures that objects point to live) is the part that ran out and picks the message accordingly [Src: HotSpot jdk-25-ga, metaspace.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/memory/metaspace.cpp). In the lab, a child that defined one hidden class after another, keeping each, ended with `Metaspace` under `-XX:MaxMetaspaceSize=16m` and with `Compressed class space` under `-XX:CompressedClassSpaceSize=16m` [Lab: OomMessagesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/OomMessagesTest.java). In a service, the cause is almost always classes that are created and never unloaded: a class-loader leak after redeploys, or code that generates classes per tenant, script or request; [08 §1](08-jvm-memory-and-class-loading.md#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory) has the area and [Q08.18](08-jvm-memory-and-class-loading.md#q08-18) the leak. The first evidence is the number of loaded classes over time (`-Xlog:class+load`, `-Xlog:class+unload`, or the class-loading MXBean), not a heap histogram, although a heap dump still helps: the class loaders and `Class` objects that pin the metadata are heap objects.

**Direct buffer memory.** `ByteBuffer.allocateDirect` takes memory outside the heap, and `java.nio.Bits` keeps a running total against a limit. When a reservation does not fit, it waits for reference processing, calls `System.gc()` so that unreachable buffers release their memory, retries with nine back-off sleeps (about half a second in total), and then throws [Src: JDK 25, java.nio.Bits](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/nio/Bits.java) (why `-XX:+DisableExplicitGC` breaks that last step is [09 §1](09-jvm-garbage-collection.md#1-reachability-gc-roots-and-what-a-collector-guarantees)'s). The limit is `-XX:MaxDirectMemorySize`; "if not set, the flag is ignored and the JVM chooses the size … automatically" [Doc: java man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html), and the JDK's choice is `Runtime.getRuntime().maxMemory()`, the maximum heap [Src: JDK 25, jdk.internal.misc.VM](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/jdk/internal/misc/VM.java). The message prints both numbers, and in the lab, a child with `-Xmx32m` and no direct limit ended with `limit: ` followed by exactly the value its `maxMemory()` had printed [Lab: OomMessagesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/OomMessagesTest.java). Two consequences: by default every gigabyte added to `-Xmx` also allows one more gigabyte of direct memory, so heap and direct buffers together may reach about twice `-Xmx`; and the evidence is not in the heap. The `direct` buffer pool (`BufferPoolMXBean`) reports how many direct buffers exist and how many bytes they hold [Doc: Java 25 API, BufferPoolMXBean](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/BufferPoolMXBean.html) [Lab: DirectMemoryGaugeTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/DirectMemoryGaugeTest.java), and Native Memory Tracking shows the same growth from the JVM's side ([§10](#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)). A related error is not an `OutOfMemoryError` at all: when `FileChannel.map` fails twice (with a collection in between), it throws `IOException("Map failed")` with the `OutOfMemoryError` as its cause [Src: JDK 25, sun.nio.ch.FileChannelImpl](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/sun/nio/ch/FileChannelImpl.java).

**Native threads.** Each platform thread is an operating-system thread with its own stack, whose size `-Xss` sets (1024 KB on Linux/x64 by default) [Doc: java man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html). When the operating system refuses to create one, `Thread.start()` logs a warning and throws [Src: HotSpot jdk-25-ga, jvm.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/prims/jvm.cpp). The causes are outside the heap: native memory for the stack, a per-user or per-process limit on threads, or a container limit, since the Linux `pids` controller stops new tasks being created once its limit is reached, and "PIDs used in this controller refer to TIDs", so every thread counts [Doc: Linux kernel, Control Group v2](https://github.com/torvalds/linux/blob/master/Documentation/admin-guide/cgroup-v2.rst) (the pod's PID limit is [49](49-containers-kubernetes-and-aws.md)'s). The lab does not exhaust any of these, which could disturb the machine it runs on; it asks for one thread with a 1 PiB stack, which no address space can hold. The child printed two `[warning][os,thread]` lines, `Failed to start thread "Unknown thread" - pthread_create failed (EAGAIN) for attributes: stacksize: …` and `Failed to start the native thread for java.lang.Thread "huge-stack"`, and then the error [Lab: OomMessagesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/OomMessagesTest.java). Those warning lines carry the operating system's reason and the thread's name, so search the log for `os,thread` before guessing. The first evidence is the thread count and what the threads are: a thread dump ([§7](#7-thread-dumps-states-deadlocks-and-contention)) usually shows hundreds of threads from one pool, or one new thread per request ([Q13.11](13-concurrency-executors-and-completablefuture.md#q13-11)).

**`Requested array size exceeds VM limit`.** HotSpot checks an array's length against a per-type maximum before it looks for memory, and that maximum is slightly below `Integer.MAX_VALUE` (the length minus the object header, rounded down) [Src: HotSpot jdk-25-ga, klass.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/oops/klass.cpp) [Src: HotSpot jdk-25-ga, arrayOop.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/oops/arrayOop.hpp). In the lab, `new long[Integer.MAX_VALUE]` failed with this message under `-Xmx16m` and under `-Xmx1g` alike, while `new long[Integer.MAX_VALUE - 8]` failed with `Java heap space`: the length was legal, the 16 GB were not there [Lab: OomMessagesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/OomMessagesTest.java). The JDK's growable arrays (`ArrayList`, among others) grow through `ArraysSupport.newLength`, whose soft maximum of `Integer.MAX_VALUE - 8` exists so that growth does not trip this limit "even if there is sufficient heap available" [Src: JDK 25, jdk.internal.util.ArraysSupport](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/jdk/internal/util/ArraysSupport.java). The message is about one allocation, not about memory, so the stack trace (which names the allocation) is the whole investigation.

**After the throw: one thread, not the JVM.** An `OutOfMemoryError` is thrown in the thread whose allocation failed and travels up its stack like any other throwable. If nothing catches it, that thread ends; the JVM ends only when no non-daemon threads are left ([06 §5](06-java-exceptions-strings-io.md#5-exceptions-at-boundaries-and-uncaught-exceptions)). In a pool the error usually does not even end the thread. In the lab, a child with a 32 MB heap submitted a task that failed with `Java heap space`, got the error back from `Future.get()` as the cause of an `ExecutionException`, ran the next task on the same pool, and exited with status 0; a job scheduled with `scheduleAtFixedRate` failed on its third run, was never run again, and the JVM printed nothing about it [Lab: PoolOomTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/PoolOomTest.java). That is the standard pool behavior from [06 §5](06-java-exceptions-strings-io.md#5-exceptions-at-boundaries-and-uncaught-exceptions), now with a real error: the service stays up with part of it broken, and if the heap had filled up rather than refused one huge request, it is still nearly full for every other thread.

**The flags that turn an error into evidence and a restart.** HotSpot has one internal function, `report_java_out_of_memory`, that runs the first time a JVM-detected out-of-memory condition is reported, and it acts on four flags in a fixed order: `-XX:+HeapDumpOnOutOfMemoryError` writes the dump ([§8](#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)); `-XX:OnOutOfMemoryError="<command>"` runs the commands; `-XX:+CrashOnOutOfMemoryError` prints `Aborting due to java.lang.OutOfMemoryError: <message>` and stops the JVM as a fatal error, writing the `hs_err_pid<pid>.log` crash report (and a core file where core dumps are enabled); `-XX:+ExitOnOutOfMemoryError` prints `Terminating due to java.lang.OutOfMemoryError: <message>` and exits immediately with status 3, "no cleanup hooks run" [Src: HotSpot jdk-25-ga, debug.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/utilities/debug.cpp). The exit and crash flags are `false` by default and absent from the Java 25 man page; HotSpot's flag table describes them ("JVM exits on the first occurrence of an out-of-memory error thrown from JVM") [Src: HotSpot jdk-25-ga, globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/globals.hpp); the man page documents `OnOutOfMemoryError`, which runs the commands "when an `OutOfMemoryError` exception is first thrown by the JVM" [Doc: java man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html). In the lab: `ExitOnOutOfMemoryError` ended a filling child with exit code 3 and that line, and ended the scheduled-job child the same way although its error would have been stored in a `Future` [Lab: OomFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/OomFlagsTest.java) [Lab: PoolOomTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/PoolOomTest.java), because the flag acts where the JVM detects the condition, before any Java code sees the error; `CrashOnOutOfMemoryError` left an `hs_err` file headed `fatal error: OutOfMemory encountered: Java heap space`; and `OnOutOfMemoryError=touch <dir>/oom-%p.flag` ran through `/bin/sh -c` with the process id in the name [Lab: OomFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/OomFlagsTest.java).

**What the flags do not see.** `report_java_out_of_memory` is called by the heap allocator (for `Java heap space` and `GC overhead limit exceeded`), by Metaspace (for `Metaspace` and `Compressed class space`) and by the array-length check, and by nothing else [Src: HotSpot jdk-25-ga, memAllocator.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/memAllocator.cpp) [Src: HotSpot jdk-25-ga, metaspace.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/memory/metaspace.cpp) [Src: HotSpot jdk-25-ga, klass.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/oops/klass.cpp). The thread-start code throws its error without it [Src: HotSpot jdk-25-ga, jvm.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/prims/jvm.cpp), and the direct-buffer error is an ordinary `throw` in Java code. So in the lab, with `-XX:+ExitOnOutOfMemoryError` set, the heap, array-size and Metaspace children ended with status 3 and the `Terminating` line, while the direct-buffer and native-thread children ended with status 1 and an ordinary stack trace, exactly as without the flag; with `-XX:+HeapDumpOnOutOfMemoryError`, the Metaspace child wrote a dump and the direct-buffer child wrote none [Lab: OomFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/OomFlagsTest.java). The man page's narrower sentence, that `HeapDumpOnOutOfMemoryError` and `OnOutOfMemoryError` apply "only to `OutOfMemoryError` exceptions caused by Java Heap exhaustion" [Doc: java man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html), is the safe reading for planning; the lab shows HotSpot 25 also covering Metaspace and array size, and nothing covering direct buffers or threads. A service that relies on `ExitOnOutOfMemoryError` to restart therefore still needs its own signal for those two kinds (the Production scenario below).

### Code

**Reading the message.** The approach: classify the error by the text after `java.lang.OutOfMemoryError: `, because that is the one piece of information every log has, and carry with each kind the two facts the response depends on: which area ran out, and whether HotSpot's out-of-memory flags react to it. Steps: (1) strip the class name, so a whole log line works as well as `getMessage()`; (2) match the known message prefixes, including the Java 8 and 11 wordings that older services still print; (3) fall back to `UNKNOWN`, because Java code can throw `OutOfMemoryError` with any message.

```java
package dev.interview.jvm.m10.s09;

import java.util.Arrays;
import java.util.List;

// Reads the first thing to read after an OutOfMemoryError: its message, which names the memory that ran out. Each
// kind records whether HotSpot reports it through its OutOfMemoryError hook, the one that -XX:+ExitOnOutOfMemoryError,
// -XX:+CrashOnOutOfMemoryError, -XX:+HeapDumpOnOutOfMemoryError and -XX:OnOutOfMemoryError act on
// (report_java_out_of_memory in HotSpot's debug.cpp). The direct-buffer error is thrown by Java code in java.nio.Bits
// and the native-thread error by the thread-start code without that hook, so none of those flags fire for them.
// Older message texts (Java 8 and 11) are recognized too, because logs from older JVMs are still read.
public enum OomKind {
    JAVA_HEAP("the Java heap (-Xmx)", true, "Java heap space"),
    GC_OVERHEAD(
            "the Java heap, nearly full while the Parallel collector runs almost all the time",
            true,
            "GC overhead limit exceeded"),
    METASPACE("class metadata (-XX:MaxMetaspaceSize)", true, "Metaspace"),
    COMPRESSED_CLASS_SPACE("the compressed class space (-XX:CompressedClassSpaceSize)", true, "Compressed class space"),
    ARRAY_SIZE(
            "nothing: one array longer than the VM supports was requested",
            true,
            "Requested array size exceeds VM limit"),
    DIRECT_BUFFER("direct buffer memory (-XX:MaxDirectMemorySize)", false, "Cannot reserve ", "Direct buffer memory"),
    NATIVE_THREAD(
            "a native thread: native memory or a process or container limit",
            false,
            "unable to create native thread",
            "unable to create new native thread"),
    UNKNOWN("unknown: read the stack trace; Java code can throw OutOfMemoryError with any message", false);

    private final String exhausted;
    private final boolean jvmHookFires;
    private final List<String> messagePrefixes;

    OomKind(String exhausted, boolean jvmHookFires, String... messagePrefixes) {
        this.exhausted = exhausted;
        this.jvmHookFires = jvmHookFires;
        this.messagePrefixes = List.of(messagePrefixes);
    }

    // The message of the error, or a whole log line such as "java.lang.OutOfMemoryError: Metaspace".
    public static OomKind of(String messageOrLine) {
        String message = messageOrLine == null ? "" : stripClassName(messageOrLine);
        return Arrays.stream(values())
                .filter(kind -> kind.messagePrefixes.stream().anyMatch(message::startsWith))
                .findFirst()
                .orElse(UNKNOWN);
    }

    public String exhausted() {
        return exhausted;
    }

    // Whether -XX:+ExitOnOutOfMemoryError and its siblings react to this kind in HotSpot 25.
    public boolean jvmHookFires() {
        return jvmHookFires;
    }

    private static String stripClassName(String line) {
        String marker = "java.lang.OutOfMemoryError: ";
        int at = line.indexOf(marker);
        return at < 0 ? line : line.substring(at + marker.length());
    }
}
```
<sub>Source: [labs/jvm/src/main/java/dev/interview/jvm/m10/s09/OomKind.java](../labs/jvm/src/main/java/dev/interview/jvm/m10/s09/OomKind.java)</sub>

Tests: [Lab: OomKindTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/OomKindTest.java) (every message, old and new, and whole log lines) and [Lab: OomMessagesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/OomMessagesTest.java), which checks each real message from a child JVM against the classifier. The `jvmHookFires` column is what [Lab: OomFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/OomFlagsTest.java) asserts kind by kind. In a log pipeline the same rule is one alert per kind on the line `java.lang.OutOfMemoryError`, routed by the text after it.

**The launch-command policy.** The approach: decide before the incident what the JVM does at its first out-of-memory error: write evidence, then exit, so that the orchestrator replaces the process instead of leaving it half alive. Steps: (1) dump the heap to a mounted volume ([§8](#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)); (2) exit at the first error; (3) set explicit limits for the non-heap areas, so their errors happen at a size you chose and that fits the container budget ([§10](#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)), rather than at the defaults (unlimited Metaspace, direct memory equal to the heap).

```bash
# Launch flags (values are examples: size them from measurements, §10)
java -XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=/dumps \
     -XX:+ExitOnOutOfMemoryError \
     -XX:MaxMetaspaceSize=256m -XX:MaxDirectMemorySize=256m \
     -jar gateway.jar
```

Flags: [Doc: java man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html) [Src: HotSpot jdk-25-ga, globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/globals.hpp). What the lab's children printed with `-XX:+ExitOnOutOfMemoryError`, first for a full heap, then for a direct-buffer limit of 1 MB (2026-12-13; stack-trace lines omitted):

```text
Terminating due to java.lang.OutOfMemoryError: Java heap space
                                                   (exit code 3)

Exception in thread "main" java.lang.OutOfMemoryError: Cannot reserve 262144 bytes of direct buffer memory (allocated: 1048576, limit: 1048576)
                                                   (exit code 1)
```

The first line comes from the JVM before any Java code sees the error, so it is printed even when the heap is too full for a stack trace, and the exit code 3 tells the orchestrator's logs which death this was. The second is an ordinary uncaught exception: the flag did nothing, and in a service whose `main` thread is not the one that failed, the process would not have exited at all [Lab: OomFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/OomFlagsTest.java) [Src: HotSpot jdk-25-ga, debug.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/utilities/debug.cpp).

**Watching the pool the flags cannot see.** The approach: read the `direct` buffer pool, which the JDK publishes as a platform MXBean, and alert on its trend and its distance to the limit. Steps: (1) list the `BufferPoolMXBean`s; (2) pick the one named `direct` (a JDK 25 JVM also lists `mapped` and `mapped - 'non-volatile memory'`, for memory-mapped files; observed 2026-12-13); (3) report the buffer count and the bytes.

```java
package dev.interview.jvm.m10.s09;

import java.lang.management.BufferPoolMXBean;
import java.lang.management.ManagementFactory;

// The direct-buffer pool as the JVM reports it: how many buffers, how many bytes they hold. "Direct buffer memory"
// errors happen when this pool reaches its limit (-XX:MaxDirectMemorySize, or the maximum heap size when the flag is
// not set), so this is the number to plot and alert on before the error, not after.
public final class DirectMemoryGauge {

    private static final String DIRECT_POOL = "direct";

    private DirectMemoryGauge() {}

    public record Reading(long count, long memoryUsed, long totalCapacity) {}

    public static Reading read() {
        return ManagementFactory.getPlatformMXBeans(BufferPoolMXBean.class).stream()
                .filter(pool -> DIRECT_POOL.equals(pool.getName()))
                .findFirst()
                .map(pool -> new Reading(pool.getCount(), pool.getMemoryUsed(), pool.getTotalCapacity()))
                .orElseThrow(() -> new IllegalStateException("no direct buffer pool"));
    }
}
```
<sub>Source: [labs/jvm/src/main/java/dev/interview/jvm/m10/s09/DirectMemoryGauge.java](../labs/jvm/src/main/java/dev/interview/jvm/m10/s09/DirectMemoryGauge.java)</sub>

Tests: [Lab: DirectMemoryGaugeTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/DirectMemoryGaugeTest.java) (four 256 KB direct buffers raise the count by at least four and the capacity by at least 1 MB). Metrics libraries publish the same pools; the dashboard side is [44](44-observability-logging-metrics-slos.md)'s. For threads, the equivalent number is `ThreadMXBean.getThreadCount()` against the limits described above ([§5](#5-the-diagnostic-command-line-tools-jcmd-jstack-jmap-jstat-and-jinfo) shows the MXBeans).

### Failure modes and operations

- **A bigger heap for a non-heap error.** `Metaspace`, `Compressed class space`, `unable to create native thread` and `Requested array size exceeds VM limit` have nothing to do with `-Xmx`, and in a container with a fixed memory limit a bigger heap takes room from Metaspace, stacks and direct buffers ([§10](#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking) shows the budget). The direct-buffer case is the trap: with no `MaxDirectMemorySize`, raising `-Xmx` *does* raise the direct limit, because the default follows the heap [Lab: OomMessagesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/OomMessagesTest.java), so the error goes away and the process's worst-case footprint grows by twice the increase, which is how a Java `OutOfMemoryError` turns into a container kill ([Q10.25](#q10-25)).
- **The half-alive process.** Without `ExitOnOutOfMemoryError`, the error ends one thread or one task and the JVM carries on: a pool task's error sits in its `Future`, a periodic job stops for good, and the JVM prints nothing [Lab: PoolOomTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/PoolOomTest.java). If the heap filled up, every other thread now allocates into a nearly full heap, so the next errors land at random places, including in the middle of updating a cache or returning a connection to a pool, and the health check (a small allocation) may keep passing. Catching the error to "recover" is the same failure written by hand ([06 §4](06-java-exceptions-strings-io.md#4-custom-exceptions-the-cost-of-stack-traces-and-the-jvms-errors)); the silent periodic job is [Q06.13](06-java-exceptions-strings-io.md#q06-13).
- **The flags miss two kinds.** `ExitOnOutOfMemoryError`, `CrashOnOutOfMemoryError`, `HeapDumpOnOutOfMemoryError` and `OnOutOfMemoryError` never fire for a direct-buffer or a native-thread error [Lab: OomFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/OomFlagsTest.java). Those two leave a half-alive process even with the recommended flags, so they need their own signal: an alert on the log line, the `direct` pool and the thread count as metrics, and a liveness check that exercises the code path that allocates them.
- **The evidence was never written.** A full heap can swallow the stack trace itself: the lab's child printed only `Exception: java.lang.OutOfMemoryError thrown from the UncaughtExceptionHandler in thread "main"` [Lab: OomMessagesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/OomMessagesTest.java). Application loggers that format messages need heap too. The lines HotSpot prints itself (`Terminating due to …`, `Aborting due to …`, `Dumping heap to …`, the `[os,thread]` warnings, the GC log) do not depend on the Java heap and survive, which is one more reason to turn them on. A dump path that cannot be written loses the dump silently ([§8](#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)), and only the first error of the process triggers any of the flags [Src: HotSpot jdk-25-ga, debug.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/utilities/debug.cpp).
- **`ExitOnOutOfMemoryError` skips shutdown hooks.** The JVM leaves through `os::_exit(3)`, "quick exit with no cleanup hooks run" [Src: HotSpot jdk-25-ga, debug.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/utilities/debug.cpp): no `Runtime` shutdown hooks, so no graceful shutdown of the framework, no final flush of an asynchronous log appender, no deregistration from service discovery. Design for it: the orchestrator detects the exit, clients retry on another instance, and in-flight work must be idempotent or recoverable ([42](42-resilience-patterns.md)).
- **Native-thread errors from a container limit.** A pod with a PID limit refuses new tasks once the limit is reached, and every thread counts [Doc: Linux kernel, Control Group v2](https://github.com/torvalds/linux/blob/master/Documentation/admin-guide/cgroup-v2.rst), so a JVM with plenty of free memory can fail with `unable to create native thread`; a per-request thread or an unbounded pool reaches it first under load ([Q13.11](13-concurrency-executors-and-completablefuture.md#q13-11); pod limits are [49](49-containers-kubernetes-and-aws.md)'s). The `[os,thread]` warning names the operating system's error (`EAGAIN` in the lab) [Lab: OomMessagesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/OomMessagesTest.java).
- **Configuration, observability and deployment.** Configuration: the policy flags belong in the launch command, next to explicit `MaxMetaspaceSize` and `MaxDirectMemorySize` values that fit the container budget ([§10](#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)); `HeapDumpOnOutOfMemoryError` and `HeapDumpPath` are also manageable at run time ([§5](#5-the-diagnostic-command-line-tools-jcmd-jstack-jmap-jstat-and-jinfo)), the exit flag is not [Src: HotSpot jdk-25-ga, globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/globals.hpp). Observability: one log alert per `OutOfMemoryError` kind, the post-collection old-generation trend ([§8](#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)), the Metaspace pool, the `direct` buffer pool and the thread count as metrics, and the container's restart count with the exit code (3 for `ExitOnOutOfMemoryError`, 137 for a kernel kill, [§10](#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)). Deployment: an exit at the first error turns a slow, partial failure into a restart loop when the cause is load-driven, which is visible and is the right trade, but it needs a restart back-off and an alert on the restart rate, or the loop hides the problem as well as the half-alive process did.

> [!IMPORTANT]
> **Production scenario: "we set `ExitOnOutOfMemoryError`, and it stayed up anyway".** *As the interviewer frames it:* "Our API gateway runs with `-Xmx512m -XX:+ExitOnOutOfMemoryError -XX:+HeapDumpOnOutOfMemoryError`, so that any OOM restarts it. During last night's peak a slow downstream service made responses pile up. For forty minutes about a third of requests failed with 500s, and the logs were full of `OutOfMemoryError`. The pod never restarted, no heap dump was written, the heap graph stayed under 50%, and the health check was green the whole time. Why didn't the flags work, and what do we change?"
> **Reasoning.** Read the message first: here it is `Cannot reserve 65536 bytes of direct buffer memory (allocated: 536870912, limit: 536870912)`. That error is thrown by Java code in `java.nio.Bits`, not detected by the JVM, so none of the `-XX:…OnOutOfMemoryError` flags fire for it: no `Terminating due to` line, no dump, no exit [Src: JDK 25, java.nio.Bits](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/nio/Bits.java) [Lab: OomFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/OomFlagsTest.java). The limit in the message is 512 MB, the same as `-Xmx`: nobody set `MaxDirectMemorySize`, so the default followed the heap [Lab: OomMessagesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/OomMessagesTest.java). The heap graph and the health check were both blind to it: the buffers live outside the heap, and the health endpoint does not allocate one. The evidence that confirms the story: the `direct` buffer pool's bytes climbing to the limit as the downstream's latency rose and falling when it recovered [Lab: DirectMemoryGaugeTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/DirectMemoryGaugeTest.java), and the error lines coming from the I/O code that allocates response buffers. The fixes, in order: bound the backlog (a limit on requests in flight per downstream, and timeouts, so buffers cannot pile up without bound, [42](42-resilience-patterns.md)); set `MaxDirectMemorySize` explicitly from the measured peak and count it in the container budget ([§10](#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)); alert on the `direct` pool approaching its limit and on any `OutOfMemoryError` line; and, if a half-alive gateway is worse than a restart, make liveness fail when the I/O path reports an `OutOfMemoryError`, since the JVM will not end the process for this kind. This differs from [Q10.23](#q10-23), which is the catalogue of kinds, and from [Q10.27](#q10-27), where off-heap growth ends in a kernel kill with no Java error at all.

> [!NOTE]
> **Framework vs language.** Here, the JVMS vs HotSpot. The JVMS says *when* an `OutOfMemoryError` is thrown: when the heap, the method area, the run-time constant pool or a thread's stacks cannot get the memory they need [Doc: JVMS 25 §2.5.3](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5.3) [Doc: JVMS 25 §2.5.4](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5.4). Everything else in this section is an implementation's: Metaspace and the compressed class space as HotSpot's form of the method area, the message texts, the overhead limit and the collectors that implement it, the array-length limit, and every `-XX` flag [Src: HotSpot jdk-25-ga, universe.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/memory/universe.cpp) [Src: HotSpot jdk-25-ga, globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/globals.hpp). Direct buffers are a third layer: the class library, not the JVM, enforces their limit and throws their error [Src: JDK 25, java.nio.Bits](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/nio/Bits.java). Code that parses messages ties itself to one JVM and one release, as the Version notes show.

> [!NOTE]
> **Version notes.** Java 7 and earlier: HotSpot's preallocated errors included `PermGen space` [Src: HotSpot jdk7u, universe.cpp](https://github.com/openjdk/jdk7u/blob/master/hotspot/src/share/vm/memory/universe.cpp); Java 8 replaced the permanent generation with Metaspace, and with it the message ([08 §1](08-jvm-memory-and-class-loading.md#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory)). Java 8: `ExitOnOutOfMemoryError` and `CrashOnOutOfMemoryError` were added in update 92 [Doc: JDK 8u92 release notes](https://www.oracle.com/java/technologies/javase/8u92-relnotes.html); a failed thread start said `unable to create new native thread` [Src: HotSpot jdk8u, jvm.cpp](https://github.com/openjdk/jdk8u/blob/master/hotspot/src/share/vm/prims/jvm.cpp), and a direct buffer that did not fit said `Direct buffer memory` [Src: JDK 8u, java.nio.Bits](https://github.com/openjdk/jdk8u/blob/master/jdk/src/share/classes/java/nio/Bits.java). Java 11: the thread message reads as today (changed in JDK 10) [Src: HotSpot jdk-11-ga, os.hpp](https://github.com/openjdk/jdk/blob/jdk-11-ga/src/hotspot/share/runtime/os.hpp), while the direct-buffer message is still `Direct buffer memory` [Src: JDK 11, java.nio.Bits](https://github.com/openjdk/jdk/blob/jdk-11-ga/src/java.base/share/classes/java/nio/Bits.java). Java 17: the direct-buffer message is `Cannot reserve N bytes of direct buffer memory (allocated: A, limit: L)` (changed in JDK 13) [Src: JDK 17, java.nio.Bits](https://github.com/openjdk/jdk/blob/jdk-17-ga/src/java.base/share/classes/java/nio/Bits.java). Java 25 (default): the messages in this section [Lab: OomMessagesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/OomMessagesTest.java). `OomKind` recognizes the older wordings for logs from older services [Lab: OomKindTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/OomKindTest.java).

### Best practices and anti-patterns

- Do read the whole message, and the way the process ended, before any change, because the message names the area that ran out and only two of the seven messages are about the heap [Src: HotSpot jdk-25-ga, universe.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/memory/universe.cpp) [Lab: OomMessagesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/OomMessagesTest.java).
- Do run production JVMs with `-XX:+ExitOnOutOfMemoryError` (or `CrashOnOutOfMemoryError` where crash reports are collected) plus `-XX:+HeapDumpOnOutOfMemoryError` to a mounted volume, because a JVM that has had one error is in an unknown state and the dump is the only evidence that survives the restart [Lab: OomFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/OomFlagsTest.java) [Lab: PoolOomTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/PoolOomTest.java).
- Do give direct-buffer and native-thread errors their own signal (a log alert, the `direct` pool and the thread count as metrics), because the exit and dump flags never fire for them [Lab: OomFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/OomFlagsTest.java).
- Do set `MaxDirectMemorySize` and `MaxMetaspaceSize` explicitly in containers, because the defaults (the heap size, and no limit) are not sized for the container, and an explicit limit turns a slow kernel kill into a Java error with a message [Doc: java man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html) [Src: JDK 25, jdk.internal.misc.VM](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/jdk/internal/misc/VM.java).
- Do bound thread creation (pools with a maximum, no thread per request), because every platform thread is a kernel task that counts against process and container limits [Doc: Linux kernel, Control Group v2](https://github.com/torvalds/linux/blob/master/Documentation/admin-guide/cgroup-v2.rst).
- Do validate lengths read from input before allocating an array or a buffer, because a corrupt or hostile length is an `OutOfMemoryError` (or a 2 GB allocation) on demand [Lab: OomMessagesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/OomMessagesTest.java).
- **Security:** treat the `hs_err_pid<pid>.log` that `CrashOnOutOfMemoryError` writes like the heap dump of [§8](#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size), because it copies the whole command line: in the lab, a `-Dm10.db.password=…` system property appeared verbatim in the file [Lab: OomFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/OomFlagsTest.java). Pass secrets through files or a secret store rather than `-D` flags, and keep crash logs in access-controlled storage. `OnOutOfMemoryError` runs its string through `/bin/sh -c` as the JVM's user [Lab: OomFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/OomFlagsTest.java), so the string must come from the deployment configuration, never from anything a user can influence.
- Do not catch `OutOfMemoryError` (or `Throwable`) to keep serving, because the next allocation in any thread may fail next and the program's state is unknown ([06 §4](06-java-exceptions-strings-io.md#4-custom-exceptions-the-cost-of-stack-traces-and-the-jvms-errors)).
- Do not answer a non-heap error with `-Xmx`, or switch off `UseGCOverheadLimit` to make `GC overhead limit exceeded` go away, because both leave the exhausted resource as it was and only change how the failure looks.

### Misconceptions and traps

- *"Every `OutOfMemoryError` is a heap problem."* Five of the seven HotSpot 25 and JDK 25 messages name something else: Metaspace, the compressed class space, direct buffers, native threads, or an impossible array length [Lab: OomMessagesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/OomMessagesTest.java). The myth comes from the class name and from Java 7 and earlier, when class metadata lived in the permanent generation inside the Java heap ([08 §1](08-jvm-memory-and-class-loading.md#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory)).
- *"`GC overhead limit exceeded` means the GC is slow, so tune the GC."* It means the live data almost fills the heap: the Parallel collector spent more than 98% of the time collecting and recovered less than 2% of the heap, five full collections in a row [Doc: java man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html) [Src: HotSpot jdk-25-ga, gcOverheadChecker.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/gcOverheadChecker.cpp). It is `Java heap space`, announced early; the diagnosis is [§8](#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)'s. The name invites the misreading, and G1 users never see the message, so it is rarely explained.
- *"An `OutOfMemoryError` kills the JVM."* It ends the thread it reaches the top of, or less: in a pool it fails one task and the pool carries on, and the lab's child exited with status 0 after one [Lab: PoolOomTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/PoolOomTest.java). The belief comes from small programs, where the error reaches `main` and the launcher exits with status 1; services have many threads.
- *"`ExitOnOutOfMemoryError` guarantees a restart on any OOM."* It acts only on errors HotSpot itself reports: heap, Metaspace, compressed class space and array length; not on direct-buffer or native-thread errors [Lab: OomFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/OomFlagsTest.java) [Src: HotSpot jdk-25-ga, debug.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/utilities/debug.cpp). The flag's own description, "an out-of-memory error thrown from JVM", says so in four words that are easy to skip [Src: HotSpot jdk-25-ga, globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/globals.hpp).
- *"Direct memory is unlimited unless you set `MaxDirectMemorySize`."* The default limit is the maximum heap size, `Runtime.maxMemory()` [Src: JDK 25, jdk.internal.misc.VM](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/jdk/internal/misc/VM.java) [Lab: OomMessagesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/OomMessagesTest.java). The confusion comes from `-XX:+PrintFlagsFinal`, which shows `MaxDirectMemorySize = 0`, and from the man page's "the JVM chooses the size … automatically", neither of which names the number.

Questions that drill this section: [Q10.23](#q10-23), [Q10.24](#q10-24), [Q10.25](#q10-25); the off-heap drill is [Q10.27](#q10-27), and the peak-hour OOM of the playbook is [§11](#11-a-troubleshooting-playbook-cpu-spikes-slow-leaks-and-peak-hour-oom).

## 10. Containers and native memory: OOMKilled vs Java OOM, and Native Memory Tracking
<!-- ledger: architect-md-04-15, architect-md-04-21, architect-md-08-18, architect-md-04-23, architect-md-04-24, architect-md-08-05, core-java-pdf-02-11 -->
### The problem it solves

A payments API runs in Kubernetes pods with a 1 GiB memory limit and `-XX:MaxRAMPercentage=60`. Every few hours a pod restarts. `kubectl describe pod` says `Last State: Terminated, Reason: OOMKilled, Exit Code: 137`. The on-call engineer searches the logs for `OutOfMemoryError` and finds nothing; there is no heap dump, although `-XX:+HeapDumpOnOutOfMemoryError` is set; the heap graph never went above 60% of its maximum; and the last log lines before each restart are ordinary requests, cut off mid-sentence. The team's first idea is to raise the heap, which is the one change that makes the next kill come sooner.

Nothing in the JVM failed. The process as a whole used more memory than its container was allowed, and the kernel stopped it from outside, without asking the JVM and without giving it time to write anything ([09 §8](09-jvm-garbage-collection.md#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs) showed the same death for a heap sized to the limit). To diagnose it, you need three things the heap graph does not give: which death it was (the exit code), what the process's memory really is (resident memory, not the heap), and where inside the process it goes (Native Memory Tracking). This section teaches all three, the CPU side of the same container (what `availableProcessors()` returns, and which pools shrink with it), and the method for sizing a heap from measurements instead of rules of thumb. [Q10.25](#q10-25), [Q10.26](#q10-26), [Q10.27](#q10-27) and [Q10.28](#q10-28) drill it.

### Mental model

Go back to [§9](#9-outofmemoryerror-kinds-and-what-each-one-means)'s kitchen with separate stores. A Java `OutOfMemoryError` is the kitchen's own rule: a store is full, so the cook is told "no" and the kitchen keeps running. A container limit is the landlord's rule about the whole building's floor area. The landlord does not care which store grew; when the building is over its area, the landlord evicts everyone at once, without notice, and nobody gets to write a note on the way out. The heap is one store among several, so a building can be evicted while the pantry is half empty.

Two more ideas complete the picture. First, *reserved*, *committed* and *resident* are different numbers: the JVM reserves address space for the most an area could ever use, commits the part it intends to use, and only the pages actually written become resident memory (the resident set size, RSS), which is what the landlord measures. Second, the JVM's own ledger (Native Memory Tracking, NMT) lists every store the JVM runs, but not the cupboards a native library builds for itself; if the building is bigger than the JVM's ledger, the difference is in those cupboards.

```mermaid
flowchart TD
    A["Pod restarted"] --> B{"Exit code 137 /<br/>reason OOMKilled?"}
    B -- "yes" --> K["The kernel killed it: resident memory<br/>of the whole process crossed the limit"]
    K --> K1{"NMT committed total<br/>close to RSS?"}
    K1 -- "yes" --> K2["A JVM area grew: NMT baseline and<br/>summary.diff name the category"]
    K1 -- "no, RSS well above" --> K3["Memory outside the JVM's ledger:<br/>native libraries, the C allocator"]
    B -- "no" --> C{"OutOfMemoryError<br/>in the log?"}
    C -- "yes" --> C1["The JVM said no: read the message (§9)"]
    C -- "no; exit 3" --> C2["ExitOnOutOfMemoryError fired (§9)"]
    C -- "no; exit 143" --> C3["Stopped on purpose (SIGTERM):<br/>a deploy, a failed probe, a scale-down"]
```

What to notice: a Java `OutOfMemoryError` is the JVM saying no, and it leaves a message; `OOMKilled` is the kernel saying stop, and only resident-memory evidence explains it. The exit code tells the two apart before anyone opens a dashboard.

The budget of one small JVM makes the stores concrete. These are the committed sizes from `jcmd <pid> VM.native_memory summary` for the lab's child (`NativeMemoryGrower`, `-Xmx64m`, G1, JDK 25 on Linux/x64), one run on 2026-12-14, an observation rather than a rule; the rows are the categories that test asserts [Lab: NativeMemoryTrackingTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/NativeMemoryTrackingTest.java):

| Area | NMT category | Committed in the lab's child | What bounds it |
|---|---|---|---|
| Java heap | `Java Heap` | 65,536 KB | `-Xmx` or `MaxRAMPercentage` ([09 §8](09-jvm-garbage-collection.md#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)) |
| Collector structures | `GC` | 42,415 KB | the collector and the heap size; no flag of its own |
| Class metadata | `Class`, `Metaspace`, `Shared class space` | 196 + 268 + 13,928 KB | `MaxMetaspaceSize` (unlimited by default), the CDS archive ([§3](#3-warm-up-and-start-up-class-data-sharing-and-the-ahead-of-time-cache)) |
| JIT-compiled code | `Code` | 7,616 KB | `ReservedCodeCacheSize` ([§1](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation)) |
| Thread stacks and thread data | `Thread` | 903 KB for 18 threads | `-Xss` × the number of threads |
| Direct buffers and other `Unsafe` memory | `Other` | 2 KB, then 65,546 KB after 64 direct buffers of 1 MiB | `MaxDirectMemorySize` (the heap size by default, [§9](#9-outofmemoryerror-kinds-and-what-each-one-means)) |
| JIT compiler, symbols, internal, tracking itself | `Compiler`, `Symbol`, `Internal`, `Native Memory Tracking`, … | about 3,200 KB together | nothing you set directly |
| Native libraries' own `malloc` | none | not tracked | nothing in the JVM |
| **Total** | `Total` | **134,058 KB**; the process's resident size was 41,424 KB | the container limit, on resident memory |

What to notice: the heap is half of this budget, not all of it, and a direct-buffer burst doubled the total without touching the heap. The total committed is also *above* the resident size here, because a commit is a promise the kernel fills only when pages are written; the next subsection explains both.

### How it actually works

**Two deaths.** A Java `OutOfMemoryError` happens inside the JVM: an allocation in one of its areas fails, an error object is thrown in one thread, and the process carries on ([§9](#9-outofmemoryerror-kinds-and-what-each-one-means)). A container kill happens outside it. On Linux, a container's memory limit is the cgroup's `memory.max`: "If a cgroup's memory usage reaches this limit and can't be reduced, the OOM killer is invoked in the cgroup" [Doc: Linux kernel, Control Group v2](https://github.com/torvalds/linux/blob/master/Documentation/admin-guide/cgroup-v2.rst). The OOM killer ends the process with `SIGKILL`, which cannot be caught, so no Java code runs; Kubernetes then reports the container as `terminated` with `reason: OOMKilled` and `exitCode: 137` [Doc: Kubernetes docs, Assign Memory Resources](https://kubernetes.io/docs/tasks/configure-pod-container/assign-memory-resource/). The number is the Unix convention for death by a signal, 128 plus the signal number, which the JDK itself follows when it reports a child's exit value: "the best value to return is 0x80 + signal number, because that is what all Unix shells do" [Src: JDK 25, ProcessHandleImpl_unix.c](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/unix/native/libjava/ProcessHandleImpl_unix.c). `SIGKILL` is 9, so 137; `SIGTERM` is 15, so 143. In the lab, a child JVM with a shutdown hook was sent each signal: after `SIGKILL` it exited with 137 and printed nothing after its ready line, and after `SIGTERM` it ran the hook and exited with 143, because the JDK handles `TERM` by running the shutdown sequence and exiting with the signal number plus 128 [Lab: KillSignalTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/KillSignalTest.java) [Src: JDK 25, java.lang.Terminator](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Terminator.java). That is why an OOM kill leaves no evidence from inside: no `OutOfMemoryError`, none of the `-XX:…OnOutOfMemoryError` flags, no heap dump, no shutdown hook, no final flush of a log buffer.

**What the kernel counts.** The memory controller charges a cgroup for "userland memory - page cache and anonymous memory" and for kernel structures such as dentries and inodes [Doc: Linux kernel, Control Group v2](https://github.com/torvalds/linux/blob/master/Documentation/admin-guide/cgroup-v2.rst). For a JVM, the anonymous memory is everything the process has written to: the touched part of the heap, Metaspace, the code cache, every thread's used stack, direct buffers, the collector's tables, the JIT compiler's working memory and whatever native libraries allocate; the areas themselves are [08 §1](08-jvm-memory-and-class-loading.md#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory)'s and [Q08.04](08-jvm-memory-and-class-loading.md#q08-04)'s. The resident set size (RSS, the `VmRSS` line of `/proc/<pid>/status`) is the per-process view of the anonymous part, and it is the number to compare with the limit (page cache from memory-mapped files is charged to the cgroup as well).

**Reserved, committed, resident.** The JVM reserves address space for each area's maximum and commits what it means to use; the Troubleshooting Guide's own example is a heap started with `-Xms100m -Xmx1000m`, which reserves 1000 MB and commits 100 MB, "only committed memory is actually used" [Doc: Java 25 Troubleshooting Guide, Native Memory Tracking](https://docs.oracle.com/en/java/javase/25/troubleshoot/diagnostic-tools.html#GUID-1F53A50E-86FF-491D-A023-8EC4F1D1AC77). Committed is still not resident: Linux gives a committed page physical memory only when it is first written. In the lab, a fresh 64 MB-heap child reported 134,058 KB committed in NMT while its RSS was 41,424 KB, and the test asserts that RSS is below the committed total [Lab: NativeMemoryTrackingTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/NativeMemoryTrackingTest.java); [09 §8](09-jvm-garbage-collection.md#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs) showed the same for the heap with and without `-XX:+AlwaysPreTouch`. Thread stacks show the gap best. Each platform thread reserves a full stack (`-Xss`, 1024 KB on Linux/x64 by default) [Doc: java man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html), but only the pages the thread has used are committed: in the lab, 200 new parked threads added 200 to NMT's thread count and at least 200 × 1024 KB to the stacks' reserved size, but less than a quarter of that to their committed size (20,800 KB, about 104 KB per thread, in one run on 2026-12-14) [Lab: NativeMemoryTrackingTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/NativeMemoryTrackingTest.java). So "threads × `-Xss`" is a worst case, reached by deep recursion or large frames, not the cost of an idle thread.

**What the JVM reads from the container.** With `-XX:+UseContainerSupport`, on by default on Linux, the JVM determines "the amount of memory and number of processors that are available to a Java process running in docker containers" and sizes itself from them; `-Xlog:os+container=trace` shows what it read [Doc: java man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html). Memory becomes the default heap size, a share of the limit set by `MaxRAMPercentage` (25% by default), which [09 §8](09-jvm-garbage-collection.md#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs) and [Q09.23](09-jvm-garbage-collection.md#q09-23) teach. `Runtime.maxMemory()` reports that heap maximum and nothing else, although its Javadoc calls it "the maximum amount of memory that the Java virtual machine will attempt to use" [Src: JDK 25, java.lang.Runtime](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Runtime.java): in the lab, a child with `-Xmx64m` reported at most 64 MiB, while the same kind of JVM commits more than twice that in total [Lab: ContainerErgonomicsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/ContainerErgonomicsTest.java) [Lab: NativeMemoryTrackingTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/NativeMemoryTrackingTest.java).

**CPUs: the quota, rounded up.** For processors, HotSpot 25 starts from the CPUs the process may run on (its affinity mask), and if the cgroup has a CPU quota it divides the quota by the period and rounds up: "all results of division are rounded up to the next whole number", and the result "will never exceed the number of active processors" [Src: HotSpot jdk-25-ga, cgroupSubsystem_linux.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/os/linux/cgroupSubsystem_linux.cpp) [Src: HotSpot jdk-25-ga, cgroupUtil_linux.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/os/linux/cgroupUtil_linux.cpp). A limit of half a CPU is therefore seen as 1, and 1.5 CPUs as 2. CPU shares are no longer used for this count, and JDK 25 refuses the old switch for them, `-XX:+UseContainerCpuShares`, with `Unrecognized VM option` [Lab: ContainerErgonomicsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/ContainerErgonomicsTest.java) (the Version notes have the history). `-XX:ActiveProcessorCount=n` overrides the count and "is honored even if UseContainerSupport is not enabled" [Doc: java man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html); the lab uses it to stand in for a container's CPU limit, and `Runtime.availableProcessors()` returned exactly `n` for 1, 2 and 4 [Lab: ContainerErgonomicsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/ContainerErgonomicsTest.java). The Javadoc adds that the value "may change during a particular invocation of the virtual machine" [Src: JDK 25, java.lang.Runtime](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Runtime.java), but the pools below read it once.

**Who sizes from the CPU count.** The man page names two: garbage collection, whose worker counts [09 §8](09-jvm-garbage-collection.md#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs) covers, and the `ForkJoinPool` common pool [Doc: java man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html). Unless the system property `java.util.concurrent.ForkJoinPool.common.parallelism` sets it, the common pool's parallelism is `availableProcessors() - 1`, at least 1 [Src: JDK 25, java.util.concurrent.ForkJoinPool](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ForkJoinPool.java). In the lab: 1 CPU gave parallelism 1, 2 CPUs also 1, 4 CPUs 3 [Lab: ContainerErgonomicsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/ContainerErgonomicsTest.java). The common pool runs parallel streams and every `CompletableFuture` `…Async` call made without an executor (the pool itself is [13 § 7](13-concurrency-executors-and-completablefuture.md#7-forkjoinpool-work-stealing-and-the-common-pool)'s subject); application code that sizes its own pools from `availableProcessors()` shrinks the same way. In Java 25, `CompletableFuture` uses the common pool even when its parallelism is 1 (in the lab, the task ran on `ForkJoinPool.commonPool-worker-1`), while Java 8 to 24 started a new thread for every async task when the parallelism was below 2 [Lab: ContainerErgonomicsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/ContainerErgonomicsTest.java) [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java) [Src: JDK 24, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-24-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java).

**Native Memory Tracking (NMT).** NMT is HotSpot's ledger of its own native memory. It is chosen at start-up with `-XX:NativeMemoryTracking=off|summary|detail`: `off` is the default, `summary` "tracks memory usage only by JVM subsystems, such as Java heap, class, code, and thread", and `detail` also tracks "individual CallSite, individual virtual memory region and its committed regions" [Doc: java man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html). It cannot be switched on in a running JVM: in the lab, `jcmd <pid> VM.native_memory summary` against a JVM started without the flag answered `Native memory tracking is not enabled` and still exited with 0, so a script must read the text, not the exit code [Lab: NativeMemoryTrackingTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/NativeMemoryTrackingTest.java). With it on, `jcmd`'s `VM.native_memory` command takes `summary`, `detail`, `baseline` ("baseline current memory usage, so it can be compared against in later time"), `summary.diff`, `detail.diff`, `statistics` and `scale` [Doc: jcmd 25 man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html). In the lab, a JDK 25 summary listed, among others, `Java Heap`, `Class`, `Metaspace`, `Thread`, `Code`, `GC`, `Compiler`, `Internal`, `Other`, `Symbol`, `Native Memory Tracking` and `Arena Chunk`, each with reserved and committed sizes, and the heap's reserved size equal to `-Xmx` [Lab: NativeMemoryTrackingTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/NativeMemoryTrackingTest.java); the Troubleshooting Guide describes each category, `Other` being "memory not covered by another category" [Doc: Java 25 Troubleshooting Guide, Native Memory Tracking](https://docs.oracle.com/en/java/javase/25/troubleshoot/diagnostic-tools.html#GUID-1F53A50E-86FF-491D-A023-8EC4F1D1AC77).

**Baseline and diff: where growth goes.** A snapshot says how big each area is; a leak hunt needs what *changed*. The workflow is a baseline once the service is warm, then `summary.diff` (or `detail.diff`, which names call sites) later, and each line then carries the change after its value [Doc: Java 25 Troubleshooting Guide, Native Memory Tracking](https://docs.oracle.com/en/java/javase/25/troubleshoot/diagnostic-tools.html#GUID-1F53A50E-86FF-491D-A023-8EC4F1D1AC77). Direct buffers land in `Other`, because the memory behind `ByteBuffer.allocateDirect` comes from `Unsafe.allocateMemory`, which HotSpot implements as `os::malloc(sz, mtOther)` [Src: HotSpot jdk-25-ga, unsafe.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/prims/unsafe.cpp). In the lab, a child took a baseline, allocated 64 direct buffers of 1 MiB and wrote every page: the diff showed `Other` up by 64 MiB (65,536 KB exactly in the runs observed), `Java Heap` unchanged, and the RSS up by about the same amount [Lab: NativeMemoryTrackingTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/NativeMemoryTrackingTest.java). The `direct` buffer pool of [§9](#9-outofmemoryerror-kinds-and-what-each-one-means) reports the same growth from Java's side, without NMT.

**What NMT cannot see.** "NMT doesn't track memory allocations by non-JVM code" [Doc: Java 25 Troubleshooting Guide, Native Memory Tracking](https://docs.oracle.com/en/java/javase/25/troubleshoot/diagnostic-tools.html#GUID-1F53A50E-86FF-491D-A023-8EC4F1D1AC77). A JNI library, a compression or crypto library with its own allocator, or code that calls the C library through the Foreign Function & Memory API allocates where the JVM's ledger never looks. The lab shows it directly: a child called `malloc` through the FFM API 64 times for 1 MiB and wrote every page; its RSS grew by at least 90% of 64 MiB, while NMT's committed total grew by less than half of that (about 8 MB in one run, the FFM machinery itself) [Lab: NativeMemoryTrackingTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/NativeMemoryTrackingTest.java). So the rule from [Q08.04](08-jvm-memory-and-class-loading.md#q08-04) holds: when RSS stays well above NMT's committed total and the gap grows, the growth is in native code or in the C allocator, and the next tools are the operating system's (`pmap`, the allocator's own statistics), not the JVM's. Memory the C allocator keeps after the JVM frees it is the other source of that gap, which `-XX:TrimNativeHeapInterval` addresses on glibc ([Q08.04](08-jvm-memory-and-class-loading.md#q08-04)).

**What NMT costs.** The Troubleshooting Guide states that enabling NMT "will result in a 5-10 percent JVM performance drop" and adds "2 machine words to all malloc memory as a malloc header" [Doc: Java 25 Troubleshooting Guide, Native Memory Tracking](https://docs.oracle.com/en/java/javase/25/troubleshoot/diagnostic-tools.html#GUID-1F53A50E-86FF-491D-A023-8EC4F1D1AC77); it reports its own overhead as the `Native Memory Tracking` category (107 KB in the lab's small child). `detail` costs more than `summary`, because it records a call stack per allocation site. Treat the published figure as Oracle's estimate, and measure on your own workload before leaving it on.

**The budget method.** Sizing then follows from measurement: run the service at peak load with `summary` tracking, read the committed total minus the `Java Heap` line (the non-heap part), add a headroom for what NMT cannot see and for growth, and give the heap the rest of the limit, as a `MaxRAMPercentage` ([09 §8](09-jvm-garbage-collection.md#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)) so that the heap follows the limit when the pod is resized ([49](49-containers-kubernetes-and-aws.md) owns the pod's requests and limits). A headroom of 25–30% of the limit is a common starting point in team guidelines, not a measured constant; replace it with the gap you measure between RSS and NMT's total. `HeapBudget` in the Code below is this arithmetic.

### Code

**Reading NMT as numbers.** The approach: turn `jcmd`'s text into one record per category, so that a test, a script or a canary check can compare runs instead of a person reading two screens. Steps: (1) treat the "not enabled" answer as a report of its own, because `jcmd` exits with 0 for it; (2) read the `Total:` line; (3) read every line that starts with `-` as a category, with the optional `+N`/`-N` change that `summary.diff` prints after each value; (4) derive the non-heap committed size, the input of the budget.

```java
package dev.interview.jvm.m10.s10;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// What `jcmd <pid> VM.native_memory summary` (or `summary.diff`) printed, as numbers: the total and one Amount per
// category, in KB (the default scale). A diff line carries the change since the baseline after each value
// ("committed=200149KB +65694KB"); a summary has none, so its deltas are 0. A JVM started without
// -XX:NativeMemoryTracking answers "Native memory tracking is not enabled", which parses as a disabled report.
public record NmtReport(boolean enabled, Amount total, Map<String, Amount> categories) {

    public static final String JAVA_HEAP = "Java Heap";

    private static final String DISABLED = "Native memory tracking is not enabled";
    private static final String AMOUNT = "reserved=(\\d+)KB(?: ([+-]\\d+)KB)?, committed=(\\d+)KB(?: ([+-]\\d+)KB)?";
    private static final Pattern TOTAL = Pattern.compile("^Total: " + AMOUNT);
    private static final Pattern CATEGORY = Pattern.compile("^-\\s+(.+?) \\(" + AMOUNT);

    public record Amount(long reservedKb, long reservedDeltaKb, long committedKb, long committedDeltaKb) {}

    public static NmtReport parse(List<String> lines) {
        if (lines.stream().anyMatch(line -> line.contains(DISABLED))) {
            return new NmtReport(false, new Amount(0, 0, 0, 0), Map.of());
        }
        Amount total = lines.stream()
                .map(TOTAL::matcher)
                .filter(Matcher::find)
                .findFirst()
                .map(matcher -> amount(matcher, 1))
                .orElseThrow(() -> new IllegalArgumentException("no 'Total:' line in " + lines));
        Map<String, Amount> categories = new LinkedHashMap<>();
        for (String line : lines) {
            Matcher matcher = CATEGORY.matcher(line);
            if (matcher.find()) {
                categories.put(matcher.group(1), amount(matcher, 2));
            }
        }
        return new NmtReport(true, total, Map.copyOf(categories));
    }

    public Optional<Amount> category(String name) {
        return Optional.ofNullable(categories.get(name));
    }

    // Everything the JVM committed outside the Java heap: the part of the container budget that -Xmx does not set.
    public long nonHeapCommittedKb() {
        long heap = category(JAVA_HEAP).map(Amount::committedKb).orElse(0L);
        return total.committedKb() - heap;
    }

    private static Amount amount(Matcher matcher, int first) {
        return new Amount(
                number(matcher.group(first)),
                number(matcher.group(first + 1)),
                number(matcher.group(first + 2)),
                number(matcher.group(first + 3)));
    }

    private static long number(String digits) {
        return digits == null ? 0 : Long.parseLong(digits);
    }
}
```
<sub>Source: [labs/jvm/src/main/java/dev/interview/jvm/m10/s10/NmtReport.java](../labs/jvm/src/main/java/dev/interview/jvm/m10/s10/NmtReport.java)</sub>

Tests: [Lab: NmtReportTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/NmtReportTest.java) (lines copied from a real summary and a real diff), and [Lab: NativeMemoryTrackingTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/NativeMemoryTrackingTest.java), which parses live `jcmd` output from child JVMs.

**The commands behind it.** The approach: switch tracking on at start-up in a canary or a reproduction, take a baseline once the service is warm, and diff after the growth you are hunting. Steps: (1) start with `summary`; (2) baseline after warm-up; (3) `summary.diff` at peak or hours later, compared with the RSS of the same moment.

```bash
java -XX:NativeMemoryTracking=summary -XX:MaxRAMPercentage=60 -jar payments.jar
jcmd <pid> VM.native_memory baseline
# hours later, or at peak
jcmd <pid> VM.native_memory summary.diff scale=MB
grep VmRSS /proc/<pid>/status
```

Options: [Doc: java man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html) [Doc: jcmd 25 man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html). The lines that matter from the lab's direct-buffer child (2026-12-14, KB; other categories omitted):

```text
Total: reserved=1573741KB +65690KB, committed=200149KB +65694KB
-                 Java Heap (reserved=65536KB, committed=65536KB)
-                     Other (reserved=65546KB +65536KB, committed=65546KB +65536KB)
```

Read it from the top: the total grew by 64 MiB, the heap did not move, and `Other`, where direct buffers are counted, carries the whole change [Lab: NativeMemoryTrackingTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/NativeMemoryTrackingTest.java). Had the RSS grown by 64 MiB with a flat total, the growth would have been outside NMT.

**The budget as arithmetic.** The approach: make the sizing rule explicit and testable instead of a number copied between services. Steps: (1) take the container limit and the measured non-heap committed size at peak; (2) reserve the headroom fraction of the limit; (3) give the heap what remains, as a percentage rounded down, and refuse a limit that leaves nothing.

```java
package dev.interview.jvm.m10.s10;

// The budget method for a container: the limit pays for the whole process, so the heap gets what is left after the
// memory measured outside the heap (NMT's committed total minus the Java heap, taken under peak load) and a headroom
// for what NMT cannot see (native libraries, the C allocator). The result is a -XX:MaxRAMPercentage value, rounded
// down, because that flag sizes the heap as a share of the limit the JVM reads from the container.
public final class HeapBudget {

    private HeapBudget() {}

    public static int maxRamPercentage(long containerLimitBytes, long nonHeapBytes, double headroomFraction) {
        if (containerLimitBytes <= 0 || nonHeapBytes < 0) {
            throw new IllegalArgumentException("limit must be positive and non-heap memory non-negative");
        }
        if (headroomFraction < 0 || headroomFraction >= 1) {
            throw new IllegalArgumentException("headroom must be a fraction in [0, 1): " + headroomFraction);
        }
        long headroomBytes = (long) (containerLimitBytes * headroomFraction);
        long heapBytes = containerLimitBytes - nonHeapBytes - headroomBytes;
        if (heapBytes <= 0) {
            throw new IllegalArgumentException("no room for a heap: non-heap " + nonHeapBytes + " + headroom "
                    + headroomBytes + " >= limit " + containerLimitBytes);
        }
        return (int) (heapBytes * 100 / containerLimitBytes);
    }
}
```
<sub>Source: [labs/jvm/src/main/java/dev/interview/jvm/m10/s10/HeapBudget.java](../labs/jvm/src/main/java/dev/interview/jvm/m10/s10/HeapBudget.java)</sub>

Tests: [Lab: HeapBudgetTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/HeapBudgetTest.java): a 2048 MiB limit with 400 MiB measured outside the heap and a 25% headroom gives `MaxRAMPercentage=55`; with no headroom it would be 80, which leaves nothing for memory NMT cannot see.

### Failure modes and operations

- **The heap fits, the process does not.** With `-Xmx` at or near the limit, the total crosses the limit as soon as the heap grows into its maximum, so the kill comes at the first peak, not at start-up, and it leaves no `OutOfMemoryError` and no dump ([09 §8](09-jvm-garbage-collection.md#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs) owns the sizing rule) [Lab: KillSignalTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/KillSignalTest.java). Raising the limit without changing the heap's share only moves the date, because `MaxRAMPercentage` grows the heap with it.
- **Direct memory follows the heap.** With no `MaxDirectMemorySize`, the direct-buffer limit equals the maximum heap ([§9](#9-outofmemoryerror-kinds-and-what-each-one-means)), so heap and direct buffers together may reach about twice the heap. Under load, a slow downstream makes response buffers pile up; with a container limit below that worst case, the kernel kill comes before the Java error [Lab: NativeMemoryTrackingTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/NativeMemoryTrackingTest.java) [Src: JDK 25, jdk.internal.misc.VM](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/jdk/internal/misc/VM.java). An explicit limit that fits the budget turns the kill into a Java error with a message.
- **Thread count under load.** Each platform thread commits the stack pages it touches, about 104 KB for an idle thread in the lab, more for deep call chains, up to `-Xss` [Lab: NativeMemoryTrackingTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/NativeMemoryTrackingTest.java). An unbounded pool or a thread per request ([13 § 5](13-concurrency-executors-and-completablefuture.md#5-sizing-pools-cpu-bound-vs-io-bound-work-separate-pools-and-what-to-measure)) grows resident memory with traffic, and the `Thread` line of an NMT diff shows it with the count.
- **Native libraries.** Memory allocated by native code never appears in NMT [Lab: NativeMemoryTrackingTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/NativeMemoryTrackingTest.java), so a budget built only from NMT is short by exactly the part that is hardest to see. The signal is a widening gap between RSS and NMT's committed total over time.
- **Pools that shrink with a CPU limit.** A quota of 0.5 or 1 CPU makes `availableProcessors()` 1, the common pool's parallelism 1, and every pool sized from the CPU count minimal [Lab: ContainerErgonomicsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/ContainerErgonomicsTest.java). Under load, parallel work queues behind one worker; the Production scenario below is this incident.
- **NMT left at `detail` in production.** It costs CPU and memory on every native allocation, and Oracle's figure is a 5–10% slowdown [Doc: Java 25 Troubleshooting Guide, Native Memory Tracking](https://docs.oracle.com/en/java/javase/25/troubleshoot/diagnostic-tools.html#GUID-1F53A50E-86FF-491D-A023-8EC4F1D1AC77). Use `summary` in a canary, and `detail` in a reproduction.
- **Configuration, observability and deployment.** Configuration: the heap as `MaxRAMPercentage` from the budget, explicit `MaxDirectMemorySize` and `MaxMetaspaceSize` ([§9](#9-outofmemoryerror-kinds-and-what-each-one-means)), pool sizes set explicitly where the CPU count is small, and `-XX:NativeMemoryTracking=summary` on the canary; all are start-up flags, so each change is a restart, rolled out like code. Observability: the container's restart count with the last exit code and reason (137 and `OOMKilled` for a kernel kill, 3 for `ExitOnOutOfMemoryError`, 143 for a stop), resident memory per pod as a trend next to the heap after collection, and `availableProcessors()` logged once at start-up; dashboards are [44](44-observability-logging-metrics-slos.md)'s. Deployment: a kill takes requests in flight with it and skips every shutdown hook [Lab: KillSignalTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/KillSignalTest.java), so clients need retries on another instance and the work must be idempotent ([42](42-resilience-patterns.md)); a pod's memory request and limit, and what the scheduler does with them, are [49](49-containers-kubernetes-and-aws.md)'s.

> [!IMPORTANT]
> **Production scenario: the batch that became sequential after "right-sizing".** *As the interviewer frames it:* "To cut costs, we moved our pricing service from 4-CPU VMs to pods with `cpu: 500m` as the limit. Memory is fine and nothing errors, but the nightly repricing job, which uses `parallelStream()` and `CompletableFuture.supplyAsync` without an executor, went from 20 minutes to almost 3 hours, and request latency during the job doubled. CPU usage on the pod shows it pinned at its limit only some of the time. What happened?"
> **Reasoning.** Start from what the JVM thinks it has. HotSpot rounds a CPU quota up, so 500m is seen as one processor [Src: HotSpot jdk-25-ga, cgroupUtil_linux.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/os/linux/cgroupUtil_linux.cpp), and with one processor the common pool's parallelism is 1 [Src: JDK 25, java.util.concurrent.ForkJoinPool](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ForkJoinPool.java) [Lab: ContainerErgonomicsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/ContainerErgonomicsTest.java). The job's parallel streams and async stages, which ran on three workers before, now share one, and so does every request that uses an async stage; work that waits on I/O inside those stages holds the only worker while it waits, which is why the CPU is not even saturated. Evidence that confirms it in minutes: `availableProcessors()` and `ForkJoinPool.getCommonPoolParallelism()` logged at start-up, and a thread dump ([§7](#7-thread-dumps-states-deadlocks-and-contention)) showing a single `ForkJoinPool.commonPool-worker-1` while dozens of tasks wait. On Java 17 or 21 the same move looks different: with parallelism below 2, `CompletableFuture` started a new thread for each async task [Src: JDK 21, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-21-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java), so the dump would show hundreds of short-lived threads instead. The fix is to stop letting the CPU count decide: give blocking work its own bounded executor ([13 § 5](13-concurrency-executors-and-completablefuture.md#5-sizing-pools-cpu-bound-vs-io-bound-work-separate-pools-and-what-to-measure)), size CPU-bound pools explicitly, and either give the pod at least as many CPUs as the job needs in parallel or accept a longer batch window; `-XX:ActiveProcessorCount` can restore the old count, but it lies to every pool, GC threads included ([09 §8](09-jvm-garbage-collection.md#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)), so the quota then throttles them. This differs from [Q10.28](#q10-28), which asks what the JVM reads from the container, and from [09 §4](09-jvm-garbage-collection.md#4-hotspot-collectors-and-how-the-jvm-picks-one), where the CPU count changes the collector.

> [!NOTE]
> **Version notes.** Java 8 before update 191: no container support, so a JVM sized its heap and its pools from the host's memory and CPUs. Java 10 (and 8u191): container support, `-XX:-UseContainerSupport` to switch it off, and `-XX:ActiveProcessorCount` (JDK-8146115), with the CPU count calculated "from any specified cpu sets, cpu shares or cpu quotas" [Doc: JDK 10 release notes](https://www.oracle.com/java/technologies/javase/10-relnote-issues.html) [Doc: JDK 8u191 release notes](https://www.oracle.com/java/technologies/javase/8u191-relnotes.html). Java 15: support for cgroup v2 arrives in HotSpot [Src: HotSpot jdk-15-ga, cgroupV2Subsystem_linux.cpp](https://github.com/openjdk/jdk/blob/jdk-15-ga/src/hotspot/os/linux/cgroupV2Subsystem_linux.cpp), and the 11 update line has it too [Src: jdk11u, cgroupV2Subsystem_linux.cpp](https://github.com/openjdk/jdk11u/blob/master/src/hotspot/os/linux/cgroupV2Subsystem_linux.cpp); an older JVM on a cgroup v2 host does not see the limits. Java 19: CPU shares are ignored when counting processors (JDK-8281181), with `-XX:+UseContainerCpuShares` to restore the old behavior [Doc: JDK 19 release notes](https://www.oracle.com/java/technologies/javase/19-relnote-issues.html); Java 25 no longer accepts that flag [Lab: ContainerErgonomicsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/ContainerErgonomicsTest.java). Java 8 to 24: `CompletableFuture`'s default executor was a new thread per task when the common pool's parallelism was below 2 [Src: JDK 8u, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk8u/blob/master/jdk/src/share/classes/java/util/concurrent/CompletableFuture.java) [Src: JDK 24, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-24-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java). Java 25 (default): it always uses the common pool [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java) [Lab: ContainerErgonomicsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/ContainerErgonomicsTest.java).

### Best practices and anti-patterns

- Do read the exit code and the termination reason before any memory change, because 137 with `OOMKilled` (the kernel, resident memory), 3 (`ExitOnOutOfMemoryError`) and 143 (a stop) need three different investigations [Doc: Kubernetes docs, Assign Memory Resources](https://kubernetes.io/docs/tasks/configure-pod-container/assign-memory-resource/) [Lab: KillSignalTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/KillSignalTest.java).
- Do size the heap from measurements: NMT's non-heap committed total at peak plus a headroom, with the heap as the rest of the limit, because the heap is only one of the process's areas and the others have no single flag [Lab: NativeMemoryTrackingTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/NativeMemoryTrackingTest.java) [Lab: HeapBudgetTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/HeapBudgetTest.java).
- Do run a canary or a reproduction with `-XX:NativeMemoryTracking=summary` and take a baseline after warm-up, because NMT cannot be switched on later and only a diff shows which area grows [Doc: java man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html) [Lab: NativeMemoryTrackingTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/NativeMemoryTrackingTest.java).
- Do plot resident memory next to NMT's committed total, because a growing gap is the only sign of native memory NMT cannot see [Doc: Java 25 Troubleshooting Guide, Native Memory Tracking](https://docs.oracle.com/en/java/javase/25/troubleshoot/diagnostic-tools.html#GUID-1F53A50E-86FF-491D-A023-8EC4F1D1AC77).
- Do set `MaxDirectMemorySize` explicitly in containers, because the default follows the heap and the pair can outgrow the limit before either produces a Java error ([§9](#9-outofmemoryerror-kinds-and-what-each-one-means)).
- Do log `availableProcessors()` and the pool sizes at start-up and size important pools explicitly, because a fractional CPU limit is rounded up to a small count and the defaults shrink with it [Src: HotSpot jdk-25-ga, cgroupUtil_linux.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/os/linux/cgroupUtil_linux.cpp) [Lab: ContainerErgonomicsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/ContainerErgonomicsTest.java).
- Do not raise `-Xmx` after an `OOMKilled`, because the heap was not what failed and a bigger heap leaves less of the limit for the area that grew.
- Do not use `-XX:ActiveProcessorCount` to give the JVM more CPUs than the quota, because every pool, the GC's included, then runs more threads than the quota lets run at once.

The section has no **Security:** item: what it reads, NMT reports and the container's memory numbers, holds reserved and committed sizes per category, not the contents of memory [Lab: NativeMemoryTrackingTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/NativeMemoryTrackingTest.java). The artifacts that do hold production data are covered where they are made: heap dumps in [§8](#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size), recordings in [§6](#6-profiling-with-jdk-flight-recorder-and-mission-control), crash logs in [§9](#9-outofmemoryerror-kinds-and-what-each-one-means).

### Misconceptions and traps

- *"Exit code 137 means Java ran out of memory."* It means the process died from `SIGKILL` (128 + 9) [Src: JDK 25, ProcessHandleImpl_unix.c](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/unix/native/libjava/ProcessHandleImpl_unix.c) [Lab: KillSignalTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/KillSignalTest.java); with `OOMKilled`, the sender was the kernel enforcing the container's limit on the whole process. The JVM threw nothing. The myth exists because both are called "OOM" on dashboards, and before container support (Java 8 before update 191) a JVM sized from the host's memory really did grow its heap into the limit.
- *"If the heap is fine, memory is fine."* The heap was half of the lab child's committed memory, and 64 direct buffers doubled the total without moving the heap [Lab: NativeMemoryTrackingTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/NativeMemoryTrackingTest.java). The myth comes from the tooling: heap graphs and `Runtime` methods are what every metrics library publishes first, and `Runtime.maxMemory()` reports only the heap, although its Javadoc speaks of "the maximum amount of memory that the Java virtual machine will attempt to use" [Src: JDK 25, java.lang.Runtime](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Runtime.java) [Lab: ContainerErgonomicsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/ContainerErgonomicsTest.java).
- *"NMT shows all the memory the process uses."* It shows what the JVM allocates; memory a native library takes with `malloc` was resident but absent from NMT in the lab [Doc: Java 25 Troubleshooting Guide, Native Memory Tracking](https://docs.oracle.com/en/java/javase/25/troubleshoot/diagnostic-tools.html#GUID-1F53A50E-86FF-491D-A023-8EC4F1D1AC77) [Lab: NativeMemoryTrackingTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/NativeMemoryTrackingTest.java). NMT's committed total is not the RSS either: it was above the RSS in a fresh child, because committed pages become resident only when written. The name "Native Memory Tracking" suggests all native memory; it tracks the JVM's own.
- *"Each thread costs `-Xss` of memory."* A thread reserves its stack size, but commits only what it touches: about 104 KB per idle thread in the lab, against 1024 KB reserved [Lab: NativeMemoryTrackingTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/NativeMemoryTrackingTest.java). The rule of thumb comes from the reserved number, which tools such as NMT print first; it is still the right worst case for code with deep recursion.
- *"A 0.5-CPU limit gives the JVM half a processor's worth of threads."* The count is a whole number, rounded up, so the JVM sees 1 and sizes for 1 [Src: HotSpot jdk-25-ga, cgroupUtil_linux.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/os/linux/cgroupUtil_linux.cpp); the quota then decides how much of each period that one thread may run. The confusion comes from Kubernetes CPU units, which are fractional, while thread counts are not.

Questions that drill this section: [Q10.25](#q10-25), [Q10.26](#q10-26), [Q10.27](#q10-27), [Q10.28](#q10-28); the peak-hour OOM drill of the playbook is [§11](#11-a-troubleshooting-playbook-cpu-spikes-slow-leaks-and-peak-hour-oom).

## 11. A troubleshooting playbook: CPU spikes, slow leaks and peak-hour OOM
<!-- ledger: architect-md-04-01, architect-md-04-14, architect-md-09-04, data-storage-md-01-13, architect-answers-pdf-03-01, architect-md-02-15 -->
### The problem it solves

At 19:40 on a Friday, the checkout service's p99 latency (the time 99% of requests stay under; percentiles and how to measure them are [44](44-observability-logging-metrics-slos.md)'s) goes from 300 ms to 4 s. The heap graph looks healthy, CPU per pod is high but not pinned, and nothing new is in the error log. Three engineers join the call. One restarts the two worst pods, which recover for twenty minutes; one raises `-Xmx` in the deployment; one switches the collector, "because G1 pauses". By 21:00 the service is worse, the restarted pods are slow again, and nobody can say what the cause was, because the restart destroyed the thread states, the heap and the recording that held it, and three changes at once make every later measurement ambiguous.

This is what "automatic memory management is a leaky abstraction under load" looks like in practice: the JVM hides memory, threads and compilation until a production load makes one of them the bottleneck, and then the symptom (latency, CPU, restarts) appears far from the cause (a collector working instead of the application, a lock, a native buffer pool). Sections [§1](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation) to [§10](#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking) each taught one tool or one failure. This section assembles them into a playbook: which evidence to capture before anything changes, and four drills that go from a symptom to the evidence that separates its possible causes. It adds no new mechanism except one: how to find the thread that burns the CPU. [Q10.22](#q10-22), [Q10.27](#q10-27), [Q10.29](#q10-29) and [Q10.30](#q10-30) drill it as interview scenarios.

### Mental model

Treat an incident like a doctor treats an emergency patient, not like a mechanic with a toolbox. The doctor takes vital signs and blood samples *before* the first drug, because the drug changes what the samples would show, and writes down each treatment with its time, so the effect of each one can be read. The JVM's samples are thread dumps, a class histogram, the flight recording and the GC log; the drugs are restarts, flag changes and rollbacks. A playbook is the order of the examination: from the symptom to the few hypotheses it allows, then to the one measurement that tells them apart.

```mermaid
flowchart TD
    S{"Symptom"} --> C["CPU high"]
    S --> M["Memory grows over days"]
    S --> R["Restarts or OOM at peak"]
    S --> L["p99 bad, p50 fine"]
    C --> C1["Capture: 3 thread dumps, JFR dump, GC log"]
    C1 --> C2["Busiest thread: top -H or JFR CPU profile (§6, §7)"]
    C2 --> C3["Hot loop · GC threads · JIT after deploy · thread explosion"]
    M --> M1["Capture: post-GC trend, 2 class histograms"]
    M1 --> M2["Heap dump of live objects, dominator tree (§8)"]
    M2 --> M3["Collection that only grows · listener · cache without bound"]
    R --> R1["Capture: exit code, OOM message, NMT if on"]
    R1 --> R2["Message or 137 decides the area (§9, §10)"]
    R2 --> R3["Direct buffers · threads · Metaspace · native code"]
    L --> L1["Capture: GC and safepoint log, 3 dumps, JFR"]
    L1 --> L2["Pauses vs waits: which resource queues (§6, §7, 09 §9)"]
    L2 --> L3["GC pause · TTSP · lock · pool starvation · slow downstream"]
```

What to notice: every branch starts with a capture step and only then picks a tool; no branch starts with a restart or a flag change, because both destroy or change the evidence the next box needs.

### How it actually works

**Evidence first, one change at a time.** The playbook rests on three rules. Capture before you act, because the state that explains a JVM incident lives in the process: the threads' stacks and lock ownership exist only while the process runs, the heap is gone with the process, a kernel kill runs no shutdown hook and writes nothing on the way out [Lab: KillSignalTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/KillSignalTest.java), and a GC log written with `filecount=0` is overwritten when the JVM starts again [Lab: GcLogFormatTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s08/GcLogFormatTest.java). Change one thing at a time and keep the before and after, because two simultaneous changes make every later graph answer "which one?". And trust trends and differences over snapshots: a single thread dump cannot tell a stuck thread from a busy one, the Troubleshooting Guide's advice for loops being "a sequence of thread dumps" [Doc: JDK 25 Troubleshooting Guide, Troubleshoot Process Hangs and Loops](https://docs.oracle.com/en/java/javase/25/troubleshoot/troubleshoot-process-hangs-loops.html), and a single heap reading cannot tell a leak from a large working set ([§8](#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)).

**The first five minutes.** Read before you capture, then capture before you change. The signals to read, in this order: the error rate and latency by percentile, per instance, not the average (one bad pod hides in a mean; dashboards are [44](44-observability-logging-metrics-slos.md)'s); CPU and resident memory per pod; restarts with their exit code and reason (137 with `OOMKilled` is the kernel, 3 is `ExitOnOutOfMemoryError`, 143 a stop) [Lab: KillSignalTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/KillSignalTest.java) [Lab: OomFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/OomFlagsTest.java); the GC log's pause lines and their causes ([09 §8](09-jvm-garbage-collection.md#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)); and what changed (a deploy, a traffic shift, a dependency). Then the evidence to capture from one affected instance, cheapest first, because the cheap commands do not stop the application and the heap walks do [Lab: HeapWalkCostTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s05/HeapWalkCostTest.java): `VM.flags` and `VM.uptime`; three thread dumps a few seconds apart with `Thread.print -l` ([§7](#7-thread-dumps-states-deadlocks-and-contention)); a dump of the continuous flight recording for the last minutes ([§6](#6-profiling-with-jdk-flight-recorder-and-mission-control)); a copy of the GC log; `VM.native_memory summary` if tracking was on at start-up, because it cannot be switched on later [Lab: NativeMemoryTrackingTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/NativeMemoryTrackingTest.java); and, if memory is the symptom, a class histogram. A heap dump comes last and only on an instance taken out of traffic, because it pauses the application for a time that grows with the live heap ([§5](#5-the-diagnostic-command-line-tools-jcmd-jstack-jmap-jstat-and-jinfo)). Only then restart the instance if the service needs it, and keep one sick instance out of traffic instead of restarting all of them when the capacity allows it.

**Drill 1: CPU spike.** *Symptom:* one pod or all pods at high CPU. *Hypotheses:* application code in a loop (a retry without backoff, a regular expression with catastrophic backtracking, serialization of a huge object graph), the collector working instead of the application ([09 §8](09-jvm-garbage-collection.md#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)), the JIT compiling after a deploy ([§3](#3-warm-up-and-start-up-class-data-sharing-and-the-ahead-of-time-cache)), or too many threads each doing a little (module [Q13.11](13-concurrency-executors-and-completablefuture.md#q13-11)). *Evidence that separates them:* which threads burn the CPU. Linux's `top -H` shows threads instead of processes, and `-p` limits it to one process "and all processes in the thread group" [Doc: procps-ng top(1) man page](https://gitlab.com/procps-ng/procps/-/blob/master/man/top.1). The busiest thread's id is the kernel thread id, which a JDK 25 thread dump prints as `nid=` and in brackets after the Java thread id, in decimal, so the two match directly ([§7](#7-thread-dumps-states-deadlocks-and-contention); Java 17 printed `nid` in hex) [Lab: ThreadStatesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s07/ThreadStatesTest.java). The thread's name then classifies the cause, because `top -H` sees the JVM's own threads as well: in the lab, the kernel listed `VM Thread`, `C2 CompilerThre` (names are cut to 15 characters), `GC Thread#0` and the G1 threads next to the application's threads, none of which `ThreadMXBean` reports [Lab: HotThreadsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s11/HotThreadsTest.java). HotSpot hides its C1 and C2 compiler threads from management views on purpose [Src: HotSpot jdk-25-ga, compilerThread.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compilerThread.hpp), and its GC workers are not Java threads at all [Src: HotSpot jdk-25-ga, workerThread.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/workerThread.hpp). So GC threads at the top mean the collector ([Q09.26](09-jvm-garbage-collection.md#q09-26) is the allocation-storm version), compiler threads at the top mean warm-up or deoptimization churn ([§1](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation), [§2](#2-what-the-jit-does-inlining-devirtualization-intrinsics-and-deoptimization)), and an application thread at the top means its stack in the three dumps is the answer: the same frames in all three is a loop. Where no shell is available, a JFR CPU profile (`jfr view hot-methods`) gives the same answer from the continuous recording, by method rather than by thread [Lab: SamplingProfileTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s06/SamplingProfileTest.java). *Fix and monitor:* fix the code path, the allocation rate or the warm-up; keep CPU per pod next to GC CPU time (from the GC log or JFR) on the same dashboard so the next spike starts classified.

**Drill 2: memory that grows over days.** *Symptom:* each pod's memory climbs slowly, and every few days one ends with `OutOfMemoryError: Java heap space`. *Hypotheses:* a leak (a reference that should have been dropped) or a working set that grew with the data. *Evidence:* the old generation's occupancy *after* each collection, as a trend over hours; a rising floor is a leak, a sawtooth back to the same floor is a working set [Lab: PostGcOccupancyTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/PostGcOccupancyTest.java). Then two class histograms an hour apart: the class whose instance count only grows names the leak's type [Lab: HistogramGrowthTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/HistogramGrowthTest.java); then a live heap dump on a drained instance, where the dominator tree and the path to GC roots name the owner that keeps the objects alive [Lab: DominatorTreeTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/DominatorTreeTest.java). The usual owners are [§8](#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)'s list: a static collection that only grows, listeners never removed ([Q01.26](01-java-oop-fundamentals.md#q01-26)), a cache without a bound or with a `WeakHashMap` keyed by values that live forever ([Q04.18](04-java-collections-internals.md#q04-18)), and `ThreadLocal`s in pooled threads (module [11 § 11](11-concurrency-threads-and-jmm.md#11-threadlocal-per-thread-state-leaks-in-pools-and-inheritablethreadlocal)). *Stopgap and fix:* a scheduled restart or a bigger heap buys time with a date on it; the fix removes the reference or bounds the collection, and the post-GC floor flattening is the proof [Lab: PostGcOccupancyTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/PostGcOccupancyTest.java). [Q10.22](#q10-22) walks the whole hunt.

**Drill 3: OOM or restarts at peak hour, heap normal.** *Symptom:* pods die at the daily peak while the heap graph stays well below its maximum. *Hypotheses:* memory outside the heap (direct buffers, thread stacks, Metaspace, native libraries), or the container limit crossed by the process as a whole. *Evidence:* the way it died decides the branch. An `OutOfMemoryError` message names the area: `Cannot reserve … bytes of direct buffer memory` for direct buffers, `unable to create native thread` for threads, `Metaspace` for class metadata [Lab: OomMessagesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/OomMessagesTest.java) ([§9](#9-outofmemoryerror-kinds-and-what-each-one-means)). Exit code 137 with `OOMKilled` and no message means the kernel killed the process for its resident memory; then NMT's `summary.diff` against a baseline names the JVM area that grew, and a resident size well above NMT's total points at native code [Lab: NativeMemoryTrackingTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/NativeMemoryTrackingTest.java) ([§10](#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)). Peak hour matters because the off-heap areas grow with concurrency, not with data: more requests in flight hold more I/O buffers, and more threads commit more stack. *Fix and monitor:* explicit limits for direct memory and Metaspace that fit the container budget, bounded thread pools, and the heap sized from measurements; then the `direct` buffer pool, the thread count and resident memory per pod as metrics [Lab: DirectMemoryGaugeTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/DirectMemoryGaugeTest.java). [Q10.27](#q10-27) is this drill as a scenario.

**Drill 4: p99 bad while p50 is fine.** *Symptom:* the median is normal, the tail is not. A tail problem is something that delays *some* requests: a pause that stops all threads for a moment, a queue some requests wait in, or a dependency that is slow some of the time. *Hypotheses, in the order that is cheapest to rule out:* (1) GC pauses, whose lengths and times are in the GC log, so line them up with the slow requests ([Q09.25](09-jvm-garbage-collection.md#q09-25)); (2) time to safepoint, where the application stops longer than the GC pause because one thread was slow to reach the safepoint, which `-Xlog:safepoint` shows ([09 §9](09-jvm-garbage-collection.md#9-safepoints-and-time-to-safepoint), [Q09.28](09-jvm-garbage-collection.md#q09-28)); (3) lock contention, which shows as `BLOCKED` threads waiting for the same address across the three dumps and as JFR's `contention-by-site` view [Lab: ContentionEventTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s06/ContentionEventTest.java) ([§7](#7-thread-dumps-states-deadlocks-and-contention)); (4) pool starvation, where every worker is busy and requests queue, visible as all pool threads in the same wait in the dumps ([Q10.18](#q10-18), module [13 § 12](13-concurrency-executors-and-completablefuture.md#12-pool-exhaustion-thread-starvation-deadlock-and-slow-downstreams-diagnosis-and-design-rules)); (5) a slow downstream call, visible as threads `RUNNABLE` in a socket read (a thread in a socket read is `RUNNABLE`, not waiting [Lab: ThreadStatesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s07/ThreadStatesTest.java)) and in the client's own latency metrics. The last one grows with fan-out: if a request calls 100 backends and waits for all of them, and each backend is slow 1% of the time, the request is slow whenever any one of them is, which is 1 − 0.99¹⁰⁰ ≈ 63% of requests; the backends' p99 becomes the caller's median. Hedged requests and the other answers to that amplification are [42](42-resilience-patterns.md)'s. [Q10.30](#q10-30) asks for this order as a trade-off.

**When the dashboard looks normal.** A normal-looking graph is often the clue that a *different* resource is exhausted. A normal heap with a dying process points at memory outside the heap or at the container limit (drill 3). Normal average CPU with bad latency points at waiting, not working: locks, pools, safepoints or a downstream (drill 4). A CPU graph below the limit can still hide throttling, because a cgroup's CPU limit (`cpu.max`) is a quota per period: the cgroup's `cpu.stat` counts `nr_throttled` periods and `throttled_usec`, the time its processes were ready to run but held back [Doc: Linux kernel, Control Group v2](https://github.com/torvalds/linux/blob/master/Documentation/admin-guide/cgroup-v2.rst), and a per-minute CPU average smooths those stalls away. The general method, per-tier signals for the application, the storage and the network, and checking each resource for utilization, saturation and errors, is [54](54-architect-production-scenarios.md)'s and [44](44-observability-logging-metrics-slos.md)'s; this section supplies the JVM's part of it.

### Code

**An in-process `top -H`.** The approach: the question "which thread burns the CPU *now*" needs a difference between two readings of every thread's CPU time, not the totals, which favor old threads. `ThreadMXBean.getThreadCpuTime(id)` returns a thread's CPU time in nanoseconds, or -1 if the thread is a virtual thread, is not alive, or CPU time measurement is disabled [Src: JDK 25, java.lang.management.ThreadMXBean](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.management/share/classes/java/lang/management/ThreadMXBean.java). Steps: (1) read every live platform thread's CPU time and name; (2) read again after the interval; (3) subtract per thread id, counting a thread that started in between from zero; (4) sort, busiest first.

```java
package dev.interview.jvm.m10.s11;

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

// An in-process `top -H`: read every platform thread's CPU time twice and rank the threads by how much CPU each used
// between the two readings. The total since start says which thread was busy at some point; the difference says which
// one is busy now, which is the question during a CPU spike. Virtual threads, threads that ended and a JVM with CPU
// time measurement switched off report -1, so they are left out; a virtual thread's CPU shows on its carrier thread.
public final class HotThreads {

    public record ThreadCpu(long threadId, String name, long cpuNanos) {}

    private final ThreadMXBean threads;

    public HotThreads(ThreadMXBean threads) {
        this.threads = threads;
    }

    public static HotThreads ofThisJvm() {
        return new HotThreads(ManagementFactory.getThreadMXBean());
    }

    // One reading: the CPU time used so far by each live platform thread, keyed by thread id (ids are never reused).
    public Map<Long, ThreadCpu> sample() {
        return Arrays.stream(threads.getThreadInfo(threads.getAllThreadIds()))
                .filter(Objects::nonNull) // the thread ended between the two calls
                .map(info -> new ThreadCpu(info.getThreadId(), info.getThreadName(), cpuOf(info)))
                .filter(thread -> thread.cpuNanos() >= 0)
                .collect(Collectors.toUnmodifiableMap(ThreadCpu::threadId, Function.identity()));
    }

    // The threads that used the most CPU between the two readings, busiest first. A thread missing from the first
    // reading started in between, so all of its CPU time counts.
    public static List<ThreadCpu> busiest(Map<Long, ThreadCpu> before, Map<Long, ThreadCpu> after, int limit) {
        return after.values().stream()
                .map(thread -> new ThreadCpu(thread.threadId(), thread.name(), usedSince(before, thread)))
                .sorted(Comparator.comparingLong(ThreadCpu::cpuNanos).reversed())
                .limit(limit)
                .toList();
    }

    private long cpuOf(ThreadInfo info) {
        return threads.getThreadCpuTime(info.getThreadId());
    }

    private static long usedSince(Map<Long, ThreadCpu> before, ThreadCpu now) {
        ThreadCpu then = before.get(now.threadId());
        return then == null ? now.cpuNanos() : now.cpuNanos() - then.cpuNanos();
    }
}
```
<sub>Source: [labs/jvm/src/main/java/dev/interview/jvm/m10/s11/HotThreads.java](../labs/jvm/src/main/java/dev/interview/jvm/m10/s11/HotThreads.java)</sub>

Tests: [Lab: HotThreadsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s11/HotThreadsTest.java). A platform thread named `pricing-hot-loop` burns 200 ms of its own CPU time between the two readings while three named threads wait; it ranks first in each of three repetitions, and the waiting threads together used less than it did. Two more tests pin down what the in-process view cannot see. A virtual thread running the same loop is absent from the readings (its CPU time is -1) and the busiest entry is its carrier, a `ForkJoinPool-…` worker: a hot virtual thread looks like a busy pool. And the compiler and GC threads that `top -H` would show are absent too, so this ranking can blame application threads only. While the test was being written, one version left a virtual thread spinning by mistake, and the next test's ranking put `ForkJoinPool-1-worker-1` above the intended hot thread in all three repetitions: the same misdirection a stray loop causes in production, and the reason to read the stack of the busiest thread before trusting its name.

**The capture script.** The approach: one script, run from inside the container as the JVM's user (attach requires both, [§5](#5-the-diagnostic-command-line-tools-jcmd-jstack-jmap-jstat-and-jinfo)), collects the cheap evidence into one timestamped directory before anyone restarts anything. Steps: (1) the threads by CPU, twice, from the kernel's view; (2) flags and uptime; (3) three thread dumps a few seconds apart; (4) the flight recording's last minutes; (5) a class histogram if memory is the symptom; (6) NMT if it was enabled. The commands are the ones taught and tested in their sections; this is their order (options: [Doc: procps-ng top(1) man page](https://gitlab.com/procps-ng/procps/-/blob/master/man/top.1) [Doc: jcmd man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html)).

```bash
pid=$(pgrep -f orders.jar); out=/diagnostics/incident-$(date +%Y%m%dT%H%M%S); mkdir -p "$out"
top -H -b -n 2 -d 5 -p "$pid" > "$out/top-threads.txt"            # busiest threads, two frames 5 s apart
jcmd "$pid" VM.flags > "$out/flags.txt"; jcmd "$pid" VM.uptime >> "$out/flags.txt"
for i in 1 2 3; do jcmd "$pid" Thread.print -l > "$out/threads-$i.txt"; sleep 5; done
jcmd "$pid" JFR.dump name=continuous maxage=15m filename="$out/recording.jfr"
jcmd "$pid" GC.class_histogram > "$out/histogram-1.txt"             # memory symptoms only: walks the heap
jcmd "$pid" VM.native_memory summary > "$out/nmt.txt"               # says "not enabled" if NMT was off
cp /var/log/app/gc-"$pid".log* "$out/"
```

The `-d` (delay between frames) is a documented `top` option alongside `-b`, `-n`, `-H` and `-p` [Doc: procps-ng top(1) man page](https://gitlab.com/procps-ng/procps/-/blob/master/man/top.1). Read the second `top` frame, not the first: `%CPU` is "the task's share of the elapsed CPU time since the last screen update" [Doc: procps-ng top(1) man page](https://gitlab.com/procps-ng/procps/-/blob/master/man/top.1), so the second frame covers exactly the 5-second interval, the same difference `HotThreads` computes. Then look up the busiest thread's id as `nid=` in the three dumps ([§7](#7-thread-dumps-states-deadlocks-and-contention)).

### Failure modes and operations

- **Restarting first.** A restart is the only action that both ends the symptom and destroys its cause's evidence: the thread states and the heap go with the process, a kernel kill skips every hook [Lab: KillSignalTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/KillSignalTest.java), and a GC log without rotation is overwritten at the next start [Lab: GcLogFormatTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s08/GcLogFormatTest.java). The incident then repeats with nothing learned. Capture first (the script takes well under a minute without the heap walks), or take one sick instance out of traffic and keep it.
- **Several changes at once.** A heap increase, a collector switch and a restart in the same hour leave three explanations for whatever happens next, and some of them interact (a larger heap with the same container limit leaves less room for everything else, [§10](#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)) [Lab: NativeMemoryTrackingTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/NativeMemoryTrackingTest.java). Change one thing, record the time, and compare the same percentile before and after.
- **Averages instead of percentiles.** A mean over all pods and all requests hides one sick pod and the slow tail; every drill above starts per instance and per percentile ([44](44-observability-logging-metrics-slos.md)). The arithmetic of fan-out makes it worse: a 1%-slow dependency called 100 times per request makes about 63% of requests slow.
- **Blaming GC without the log.** "It is GC" is the default guess for any latency spike, and often wrong: a GC pause appears in the GC log with its duration, and if the slow requests do not line up with pause lines, the cause is elsewhere ([Q09.25](09-jvm-garbage-collection.md#q09-25)). The reverse also happens: the application stopped longer than the GC pause because of time to safepoint, which only `-Xlog:safepoint` shows ([09 §9](09-jvm-garbage-collection.md#9-safepoints-and-time-to-safepoint)).
- **The evidence tools hurt the patient.** Thread dumps and histograms are safepoint operations, and a heap dump pauses the application for a time that grows with the live heap; on an instance still in traffic, a dump of a large heap turns a slow service into an unavailable one ([§5](#5-the-diagnostic-command-line-tools-jcmd-jstack-jmap-jstat-and-jinfo)'s Production scenario) [Lab: HeapWalkCostTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s05/HeapWalkCostTest.java). Keep heap walks for drained instances.
- **No continuous evidence.** Without a continuous flight recording, GC logging to a mounted volume, `HeapDumpOnOutOfMemoryError` and, on a canary, NMT, every incident starts from a live capture, which is impossible after a kill. These are start-up flags, so they are a deployment decision made before the incident ([§6](#6-profiling-with-jdk-flight-recorder-and-mission-control), [§8](#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size), [§10](#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking); [Q10.19](#q10-19) designs the policy) [Doc: java man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html).
- **Configuration, observability and deployment.** Configuration: the diagnostic flags above in every production command line, and the capture script baked into the image together with the JDK's tools: `jcmd`, `jmap` and `jstack` live in the `jdk.jcmd` module [Src: JDK 25, JMap.java](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.jcmd/share/classes/sun/tools/jmap/JMap.java), so a runtime image built without it has no way to take a dump. Observability: per-instance percentiles, CPU with throttling (`nr_throttled` from the cgroup's `cpu.stat` [Doc: Linux kernel, Control Group v2](https://github.com/torvalds/linux/blob/master/Documentation/admin-guide/cgroup-v2.rst)), resident memory next to the post-GC heap, restarts with exit codes, GC pause time; dashboards are [44](44-observability-logging-metrics-slos.md)'s. Deployment: a way to take one instance out of traffic without killing it (a readiness switch, [49](49-containers-kubernetes-and-aws.md)), so that the evidence can be captured while the others serve.

### Best practices and anti-patterns

- Do write the playbook before the incident and rehearse it on a test instance, because at 19:40 on a Friday nobody remembers the order of the commands, and the script above is only useful if the image contains `jcmd` and the volume exists.
- Do capture thread dumps, the flight recording, the GC log and the exit code before any restart or flag change, because each of them describes a state that the change ends [Lab: KillSignalTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/KillSignalTest.java).
- Do start a CPU investigation from the busiest *thread*, not the busiest process, because the thread's name separates the application, the collector and the JIT compiler before any profiler runs [Lab: HotThreadsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s11/HotThreadsTest.java).
- Do read differences and trends (two `top` frames, three dumps, two histograms, the post-GC floor over hours), because one snapshot of a busy JVM is consistent with several causes [Doc: JDK 25 Troubleshooting Guide, Troubleshoot Process Hangs and Loops](https://docs.oracle.com/en/java/javase/25/troubleshoot/troubleshoot-process-hangs-loops.html) [Lab: PostGcOccupancyTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/PostGcOccupancyTest.java).
- Do classify a memory death by its message or exit code before touching a memory flag, because heap, direct memory, Metaspace, threads and the container limit each have a different fix ([§9](#9-outofmemoryerror-kinds-and-what-each-one-means), [§10](#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)).
- Do rule out p99 causes in the order GC pauses, time to safepoint, locks, pools, downstream, because each step reads evidence you already captured and the first two can be confirmed or excluded from logs alone ([Q09.25](09-jvm-garbage-collection.md#q09-25), [09 §9](09-jvm-garbage-collection.md#9-safepoints-and-time-to-safepoint)).
- Do write down each action with its time during the incident, because the post-incident review needs to match graph changes to actions, and memory of a stressful hour is unreliable.
- **Security:** collect diagnostic artifacts (heap dumps, flight recordings, thread dumps, GC and crash logs) into access-controlled storage and delete them after the analysis, because a heap dump holds the production data the process held, a recording holds the environment variables and system properties verbatim, and a thread dump maps the code and the exact JDK build [Lab: HeapDumpOnOomTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/HeapDumpOnOomTest.java) [Lab: JfrCommandsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s06/JfrCommandsTest.java) [Lab: ThreadDumpTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s07/ThreadDumpTest.java) ([§5](#5-the-diagnostic-command-line-tools-jcmd-jstack-jmap-jstat-and-jinfo), [§8](#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)). Do not paste them into tickets, chat channels or public issue trackers.
- Do not tune flags before the cause is known, because a flag change that hides the symptom (a bigger heap, a different collector) also moves the date of the next incident and removes the evidence of this one.
- Do not treat a restart or a larger heap as the fix of a leak, because both keep the leaking reference; use them as a stopgap with a date while the hunt runs ([§8](#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)).

### Misconceptions and traps

- *"High CPU means the code is slow."* High CPU means some thread is busy, and the JVM's own threads count: in the lab, the kernel's thread list included GC and compiler threads that `ThreadMXBean` never reports [Lab: HotThreadsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s11/HotThreadsTest.java). A collector running back-to-back cycles under an allocation storm ([Q09.26](09-jvm-garbage-collection.md#q09-26)) or compiler threads after a deploy ([§3](#3-warm-up-and-start-up-class-data-sharing-and-the-ahead-of-time-cache)) burn CPU without any slow application code. The myth comes from process-level CPU graphs, which add every thread of the JVM into one line.
- *"If it is fixed after a restart, it was a one-off."* A restart resets every slow-growing state at once: the heap, native memory, caches, thread pools and JIT state. A leak, a pool that fills or a native allocation that grows all "go away" after a restart and come back on the same schedule ([§8](#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)) [Lab: PostGcOccupancyTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/PostGcOccupancyTest.java). The myth survives because the restart is followed by a quiet period, which looks like proof.
- *"More memory fixes an OOM."* Only a heap OOM from a working set that genuinely grew is fixed by more heap. A leak is postponed; a direct-buffer, thread or Metaspace error is untouched; and an `OOMKilled` pod gets worse, because a larger heap leaves less of the container limit for the area that grew [Lab: OomMessagesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/OomMessagesTest.java) [Lab: NativeMemoryTrackingTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/NativeMemoryTrackingTest.java). The myth exists because "out of memory" sounds like one resource, and for the heap case it is sometimes right.
- *"The thread at the top of a thread dump's CPU column is the culprit."* The `cpu=` field is the total since the thread started, so an old thread that was busy last week can outrank the one busy now; only the difference between two dumps or two `top` frames answers "now" ([§7](#7-thread-dumps-states-deadlocks-and-contention)) [Lab: HotThreadsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s11/HotThreadsTest.java). And a hot virtual thread never appears under its own name in per-thread CPU time: its carrier does [Src: JDK 25, java.lang.management.ThreadMXBean](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.management/share/classes/java/lang/management/ThreadMXBean.java) [Lab: HotThreadsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s11/HotThreadsTest.java). The myth comes from reading one dump as a ranking.
- *"Low average CPU rules out a CPU problem."* A pod at its CPU quota is throttled for the rest of each period, and the cgroup counts it in `nr_throttled` and `throttled_usec` [Doc: Linux kernel, Control Group v2](https://github.com/torvalds/linux/blob/master/Documentation/admin-guide/cgroup-v2.rst); averaged over a minute, the bursts that hit the quota disappear while the requests caught in them wait. The myth comes from dashboards that sample CPU at a coarser interval than the quota's period.

Questions that drill this section: [Q10.22](#q10-22), [Q10.27](#q10-27), [Q10.29](#q10-29), [Q10.30](#q10-30); the diagnostics policy that makes the playbook possible is [Q10.19](#q10-19).

## Summary
Every method starts in the interpreter, which runs bytecode one instruction at a time and records a profile: call and loop counters, branches taken, receiver classes seen. A method whose counters cross their thresholds is compiled in background threads while the program keeps running, first by C1 (tier 3, still profiling), then by C2 (tier 4), which bets on that profile; trivial methods stay at tier 1, a method over 8,000 bytecode bytes is never compiled, and most methods never are. The compiled code lives in the code cache, and when the cache fills the JVM stops compiling without failing, so every method that becomes hot afterwards stays slow. "Java is interpreted, so it is slow" describes only cold code ([§1](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation)). C2's most important bet is inlining, and devirtualization makes it possible for virtual calls: a call site that has seen one or two receiver classes becomes class checks plus inlined code, while one that sees three or more in comparable shares stays a real virtual call. Every path the profile says never runs gets an uncommon trap; when a bet fails, the frame is deoptimized back into the interpreter, the code is made not entrant and the method is recompiled later, never with a wrong result. Virtual calls are not slow and `final` is not an optimization: class hierarchy analysis already inlines a method with one loaded implementation ([§2](#2-what-the-jit-does-inlining-devirtualization-intrinsics-and-deoptimization)). Start-up (loading and linking until the service can answer) and warm-up (profiling and compiling until it answers at full speed) are different problems. CDS archives parsed classes, AppCDS and dynamic archives extend that to application classes, and the AOT cache of Java 24 and 25, made by a training run, holds classes already loaded and linked and, since 25, method profiles; it holds no compiled code, so every production JVM still compiles its hot methods, only sooner. A cache made for another JDK, class path or configuration is refused with a warning under the default `AOTMode=auto`, and in the lab the refused run used no archive at all ([§3](#3-warm-up-and-start-up-class-data-sharing-and-the-ahead-of-time-cache)). A hand-written timing loop measures the JIT's state, not the code: no warm-up, on-stack replacement, dead-code elimination of unused results and constant folding of constant inputs. JMH makes the experiment fair with forks, discarded warm-up iterations, `@State` inputs and a `Blackhole`, and reports an error; more iterations only make a wrong benchmark more precise, and a JMH score is the cost of one operation in isolation, not production latency ([§4](#4-microbenchmarking-with-jmh-and-why-naive-timing-lies)).

`jcmd` reaches a running JVM through the attach mechanism, a local Unix-domain socket that the JVM opens on the first request and only for the same operating-system user, so it needs no JMX port; `jstack`, `jmap` and `jinfo` are older single-purpose clients of the same mechanism, and `jps` and `jstat` only read the performance-data file. Flags are read and manageable flags written without stopping anything, but a thread dump, a class histogram and a heap dump are safepoint operations that stop every application thread, and the histogram and the dump first force a full collection unless `-all` is given: a histogram is not free. The heap size and the collector cannot be changed at run time ([§5](#5-the-diagnostic-command-line-tools-jcmd-jstack-jmap-jstat-and-jinfo)). JDK Flight Recorder records typed events into thread-local buffers and a disk repository; its `default` settings are documented as typically under 1% overhead and meant for continuous production use, so the recording runs from launch, bounded by age and size, and the recent window is dumped at incident time. CPU samples are statistical, and a flame graph's width is a share of samples, never time order; the top of a hot-methods table is self time, while the decision is about the path that makes the method hot. A CPU profile shows where running threads spend CPU, so a service that is slow because it waits needs JFR's lock and park events or thread dumps instead. JFR has been part of OpenJDK since Java 11, and since Java 25 it corrects its samples for safepoint bias ([§6](#6-profiling-with-jdk-flight-recorder-and-mission-control)). In a thread dump the state says why a thread is not running and the lock line says what it waits for: `BLOCKED` is only for entering a `synchronized` monitor, every `java.util.concurrent` lock, queue and future parks the thread as `WAITING` or `TIMED_WAITING`, and `RUNNABLE` does not mean on a CPU, since a thread in a socket read is `RUNNABLE`. The JVM reports cycles over monitors and ownable synchronizers, not pool starvation or deadlocks through the database, and one dump cannot tell stuck from paused: three dumps a few seconds apart can ([§7](#7-thread-dumps-states-deadlocks-and-contention)). A heap dump records every object and its references. An object's retained size is what its removal would free, the dominator tree gives every retained size at once, and the path to GC roots names the field that keeps a suspect alive. The class with the most instances or bytes is rarely the leak, because histograms rank shallow sizes and containers come first; a leak is a post-collection floor that rises over hours, not memory that is high. A live dump never misses a leak, because leaked objects are reachable by definition, and a nightly restart only resets the floor ([§8](#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)).

`OutOfMemoryError` means that one memory area refused an allocation, and its message names the area. Of HotSpot 25's seven messages, only `Java heap space` and `GC overhead limit exceeded` (Parallel only) are about the heap; the others name Metaspace, the compressed class space, direct buffers (limited by default to the maximum heap size), native threads, or an array length no memory could satisfy. The error ends only the thread it reaches, so a pool survives it half-alive, and `ExitOnOutOfMemoryError` acts on the errors HotSpot itself reports, not on direct-buffer or native-thread errors: a bigger heap is the answer to one kind only ([§9](#9-outofmemoryerror-kinds-and-what-each-one-means)). An `OOMKilled` pod is different: the kernel enforces the container's limit on the whole process's resident memory with `SIGKILL`, exit code 137, and no Java code runs. The heap is one area among several, so raising `-Xmx` after a kernel kill brings the next one sooner. Native Memory Tracking, chosen at start-up, lists the JVM's own areas with a baseline and a diff to show what grew, but not the memory native libraries allocate themselves; an idle thread commits far less than `-Xss`; and the JVM rounds a CPU quota up to whole processors and sizes its GC threads and the common pool from that ([§10](#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)). The playbook captures evidence before it changes anything, because restarts and flag changes destroy what explains the incident: for a CPU spike, which thread burns the CPU, from `top -H` matched to `nid` across three dumps; for memory that grows over days, the post-collection floor, two histograms and a live dump; for deaths at peak hour with a normal heap, the exit code and the error message, then NMT; for a bad p99 with a good median, GC pauses, time to safepoint, locks, pools and downstream calls, in the order their evidence is cheapest. High CPU does not mean slow code, a fix by restart is not proof of a one-off, and a low CPU average can hide throttling ([§11](#11-a-troubleshooting-playbook-cpu-spikes-slow-leaks-and-peak-hour-oom)).

## Question bank

<a id="q10-01"></a>
### Q10.01 · Concept · How does the JVM run your bytecode: the interpreter, C1, C2 and tiered compilation
<!-- ledger: core-java-240-01-11 -->

An interviewer asks: "`javac` turns Java into bytecode, so what actually runs on the CPU, and what does the JIT compiler compile, and when?" Explain the interpreter, the C1 and C2 compilers and tiered compilation in HotSpot.

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Every method starts in the **interpreter**, which executes bytecode one instruction at a time and records a **profile**: how often the method is called, how often its loops turn, which branches are taken and which classes arrive at each call. A method that runs often is compiled to native machine code for the host CPU, in background compiler threads, while the program keeps running: first by **C1**, a fast compiler that optimizes lightly and, at tier 3, adds code that keeps profiling; then, once the profile is rich enough, by **C2**, which optimizes aggressively by betting on that profile (tier 4). That progression is **tiered compilation**. The JIT compiles one method at a time, never the whole program, most methods are never compiled at all, and C2 code is thrown away when one of its bets fails.

**Full explanation.** The specification leaves all of this open: the JVMS defines what each bytecode instruction means and lists "just-in-time, or JIT, code generation" as one way an implementation may run it [Doc: JVMS 25 §2.13](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.13). Everything below is HotSpot's design ([§1](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation)).

HotSpot 25 has five execution levels: 0 the interpreter, 1 C1 without profiling, 2 C1 with invocation and loop counters only, 3 C1 with full profiling, and 4 C2, "full profile guided optimization" [Src: HotSpot jdk-25-ga, compilationPolicy.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compilationPolicy.hpp). The usual path is 0 → 3 → 4. A method moves from 0 to 3 after about 200 calls, or 100 calls once calls plus loop iterations pass 2,000, and from 3 to 4 at 5,000, or 600 and 15,000; the policy multiplies these thresholds by a factor that grows with the compile queue, so a burst of new code is compiled less eagerly [Src: HotSpot jdk-25-ga, compiler_globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compiler_globals.hpp) [Src: HotSpot jdk-25-ga, compilationPolicy.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compilationPolicy.hpp). The same source gives the deviations: a method goes to level 2 when C2's queue is long, and a trivial method is compiled at level 1 and stays there, because C2 would produce the same code. In the lab, a 6-byte static method called two million times was compiled at tier 3, then at tier 4, and the tier-3 code was then retired [Lab: TieredCompilationTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s01/TieredCompilationTest.java); [Q10.02](#q10-02) reads that output line by line.

Three details complete the picture. Compilation is asynchronous: a hot method waits in a queue while the caller keeps running at its current level, and the compiler threads are sized from the processor count, 2 of them even on one CPU [Doc: java 25 man page, advanced JIT options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-jit-compiler-options-for-java) [Lab: CompilerThreadsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s01/CompilerThreadsTest.java). A method that is called once but loops for a long time is compiled by **on-stack replacement (OSR)**, which lets the running call jump from the interpreter into compiled code in the middle of the loop [Lab: TieredCompilationTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s01/TieredCompilationTest.java). And compiled code lives in the **code cache**, a native memory area outside the heap ([Q10.05](#q10-05)).

Why two compilers: C1 produces decent code quickly, which shortens the time spent in the interpreter, and its tier-3 code gathers the profile; C2 takes longer per method but uses that profile to inline across calls, drop branches that never ran and turn virtual calls into direct ones ([§2](#2-what-the-jit-does-inlining-devirtualization-intrinsics-and-deoptimization), [Q10.03](#q10-03)). The gap is large: in the lab, the same loop took about ten times longer with `-Xint`, which turns the compilers off, than in the default mode (wall time of the child JVM, two runs each, 2026-12-11) [Lab: TieredCompilationTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s01/TieredCompilationTest.java).

A common one-line answer, "the JIT compiles bytecode into executable code", leaves out what matters in an interview: the output is native machine code for one method at a time; it is chosen by counters and a profile collected first in the interpreter and in tier-3 code; and C2's code is speculative, so a failed bet sends execution back to the interpreter (**deoptimization**, [§2](#2-what-the-jit-does-inlining-devirtualization-intrinsics-and-deoptimization)). Compiling before the program runs is a different technique: HotSpot 25 can cache loaded classes and profiles ahead of time, but not compiled code ([§3](#3-warm-up-and-start-up-class-data-sharing-and-the-ahead-of-time-cache), [Q10.07](#q10-07)).

**Follow-ups an interviewer will ask.**
- *Why not compile every method with C2 at once?* Compilation costs CPU and code-cache space, and C2 needs a profile that does not exist yet. `-Xcomp` compiles every method on its first call, and the man page calls it a "Testing mode to exercise JIT compilers" that "should not be used in production environments" [Doc: java 25 man page, extra options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#extra-options-for-java).
- *Once a method is compiled by C2, does it stay compiled?* No. When a speculation fails (a branch that never ran is taken, a new receiver class arrives) or a class load breaks an assumption, the code is made not entrant and the method runs in the interpreter until it is compiled again [Lab: DeoptimizationTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s02/DeoptimizationTest.java) ([§2](#2-what-the-jit-does-inlining-devirtualization-intrinsics-and-deoptimization), [Q10.04](#q10-04)).
- *How do you see what the JIT is doing?* `-XX:+PrintCompilation`, or `-Xlog:jit+compilation=info:file=…` to a file; `jcmd <pid> Compiler.queue` and `jcmd <pid> Compiler.codecache` on a running JVM [Lab: TieredCompilationTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s01/TieredCompilationTest.java) [Doc: jcmd 25 man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html).
- *Is tiered compilation new?* It is already the default in Java 8's server VM [Doc: java 8 man page](https://docs.oracle.com/javase/8/docs/technotes/tools/unix/java.html); what changed since are the segmented code cache (9) and the ahead-of-time cache (24 and 25) ([§1](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation) Version notes).

**Trap to avoid.** Saying "Java is interpreted" or "the JIT compiles the application at start-up". Both miss the point interviewers probe: compilation is per method, driven by counters, guided by a profile, and reversible.

</details>

<a id="q10-02"></a>
### Q10.02 · Output · What does `-XX:+PrintCompilation` print for this hot method and this long loop: tiers, `%` and "made not entrant"

`main` calls `discount` a million times, then calls `settle` once with a loop of 200 million iterations. The program runs in a fresh JVM with `-XX:+PrintCompilation`, and `-XX:CompileOnly` limits compilation to the two methods (`-XX:CompileCommand=quiet` hides the echo of that option). Which lines does the JVM print for `discount` and `settle`, in which order, and what do `%`, `@ 4`, the tier column and the two kinds of "made not entrant" mean?

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m10/outputs/Q10_02.java
    static int discount(int cents) {
        return cents - cents / 10;
    }

    static long settle(int days) {
        long balance = 0;
        for (int day = 0; day < days; day++) {
            balance += (day % 7 == 0) ? 3 : 1;
        }
        return balance;
    }

    public static void main(String[] args) {
        long total = 0;
        for (int i = 0; i < 1_000_000; i++) {
            total += discount(i);
        }
        System.out.println(total);
        System.out.println(settle(200_000_000));
    }
```

```bash
java -XX:+PrintCompilation -XX:CompileCommand=quiet \
     -XX:CompileOnly=dev.interview.jvm.m10.outputs.Q10_02::discount,dev.interview.jvm.m10.outputs.Q10_02::settle \
     dev.interview.jvm.m10.outputs.Q10_02
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** One run printed this (2026-12-14, package shortened); five manual runs printed the same lines with other timestamps:

```text
22    1     n 0       jdk.internal.vm.Continuation::enterSpecial (native)   (static)
22    2     n 0       jdk.internal.vm.Continuation::doYield (native)   (static)
24    3       3       Q10_02::discount (7 bytes)
25    4       4       Q10_02::discount (7 bytes)
25    3       3       Q10_02::discount (7 bytes)   made not entrant: not used
450000000000
56    5 %     3       Q10_02::settle @ 4 (34 bytes)
56    6       3       Q10_02::settle (34 bytes)
56    7 %     4       Q10_02::settle @ 4 (34 bytes)
59    5 %     3       Q10_02::settle @ 4 (34 bytes)   made not entrant: OSR invalidation of lower level
366    7 %     4       Q10_02::settle @ 4 (34 bytes)   made not entrant: uncommon trap
257142858
```

What is fixed in every run: the two numbers; for `discount`, C1 code (tier 3, or tier 2 on a busy machine), then tier-4 code, then the C1 version retired as `not used`, and no `%`; for `settle`, OSR compilations marked `%` at `@ 4`, a tier-4 OSR version, and that version retired by an `uncommon trap` when the loop ends. Timestamps and compile ids vary. `discount` gets hot by being called; `settle` is called once, so only its loop can make it hot, and only on-stack replacement can move that one running call into compiled code.

**Full explanation.** The columns are those of `CompileTask::print_impl`: milliseconds since start, the compile id, five attribute columns (`%` OSR, `s` synchronized, `!` has an exception handler, `b` blocking, `n` native wrapper), the tier, the method with its bytecode size, and an optional message [Src: HotSpot jdk-25-ga, compileTask.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compileTask.cpp) ([§1](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation) reads each one). A "made not entrant" line is not a compilation: it repeats the id of the code it retires, so `5 %` on the fourth `settle` line points back at the first.

- **The two `Continuation` lines** are native wrappers (`n`, tier 0) that HotSpot prints at start-up whatever `CompileOnly` says; they are not part of the program. The lab's tests ignore them.
- **`discount`** crosses the invocation threshold of tier 3 (200 calls by default), is compiled by C1 with profiling, then crosses the tier-4 thresholds and is compiled by C2. Once the C2 code is installed, the tier-3 code is made not entrant with the reason `not used` [Src: HotSpot jdk-25-ga, compilationPolicy.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compilationPolicy.hpp) [Src: HotSpot jdk-25-ga, compiler_globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compiler_globals.hpp). On a loaded machine C1 can pick the queued task up late and compile it at tier 2 instead, which is why the test also permits 2 then 4 ([§1](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation) Code).
- **`settle`** is invoked once, so its invocation counter stays at 1; its back-edge counter, incremented on every jump back to the loop header, crosses `Tier3BackEdgeThreshold` (60,000) and later, once the loop runs in tier-3 code, `Tier4BackEdgeThreshold` (40,000) [Src: HotSpot jdk-25-ga, compiler_globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compiler_globals.hpp) [Src: HotSpot jdk-25-ga, compilationPolicy.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compilationPolicy.cpp). Each crossing produces an OSR compilation, marked `%`, whose entry point is the loop header at bytecode index 4: in `javap -c`, `4: iload_3` is the loop test and `29: goto 4` the back edge.
- **The plain tier-3 line for `settle`** (id 6) comes from the same loop event: the policy "also check[s] if there's been enough calls" and raises the regular method's level to the OSR level, so that later calls would not need OSR "during each invocation of the method" [Src: HotSpot jdk-25-ga, compilationPolicy.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compilationPolicy.cpp). It is never used here, because `settle` is never called again. The test does not assert it.
- **`OSR invalidation of lower level`**: when the tier-4 OSR version exists, the tier-3 OSR version is retired.
- **`uncommon trap`**: during 200 million iterations the profile never saw the loop exit, so C2 compiled the exit as an uncommon trap. When the loop finally ends, the trap fires and the code is retired. With `-Xlog:deoptimization=debug` the same run logs `trap_bci=6 osr_bci=4 unstable_if reinterpret`: bytecode 6 is the `if_icmpge` that leaves the loop ([§2](#2-what-the-jit-does-inlining-devirtualization-intrinsics-and-deoptimization) explains reasons and actions).

The test runs the program in a child JVM and asserts the invariants above: the two numbers, the permitted tier sequences for `discount` with every C1 version retired as `not used`, the OSR index 4 on every `%` line of `settle`, a tier-4 OSR version and its retirement by `uncommon trap` [Lab: Q10OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/outputs/Q10OutputsTest.java). It passed in 3 of 3 runs and once with six CPU-bound processes on four CPUs (2026-12-14).

**Follow-ups an interviewer will ask.**
- *What would `-XX:TieredStopAtLevel=1` print?* Only tier-1 lines: C1 without profiling, no C2, so no `made not entrant: not used` pairs [Lab: TieredCompilationTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s01/TieredCompilationTest.java). With `-Xint`, no line for either method at all.
- *Why does the JVM bother with OSR?* Without it, a long loop in a method called once would stay in the interpreter for its whole run, because the compiled version would only be used on the next call. A batch job's `main` is the classic case.
- *Is a `made not entrant: uncommon trap` line a problem?* One is normal: C2 bet that a path never runs and lost once. Many for the same method mean a bet that keeps failing; [Q10.04](#q10-04) is such a case, and the JFR `jdk.Deoptimization` event records each one in production [Src: JDK 25, default.jfc](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.jfr/share/conf/jfr/default.jfc).

**Trap to avoid.** Reading compile ids or timestamps as part of the answer, or expecting `discount` and `settle` to look alike. One method is hot by calls, the other by one loop, and the output differs because of that.

</details>

<a id="q10-03"></a>
### Q10.03 · Concept · Inlining and devirtualization: monomorphic, bimorphic and megamorphic call sites, and why a third implementation can slow a hot path

A hot loop calls `fees.calculate(order)` through a `FeeCalculator` interface. For years there was one implementation; after two new markets add two more, the call site shows up in CPU profiles although its code did not change. Explain inlining, how HotSpot devirtualizes interface and virtual calls, and when a third implementation does and does not slow the path.

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** **Inlining** copies a callee's body into its caller, so the optimizer sees both as one piece of code; it is the optimization most others depend on. A virtual or interface call cannot be inlined as such, because its target depends on the receiver's class at run time, so C2 uses the receiver classes recorded at that call site. One class seen (**monomorphic**): a class check plus the inlined method. Two (**bimorphic**): two checks, both inlined. More, in comparable shares (**megamorphic**): an ordinary virtual call, and nothing behind it can be inlined. A third implementation slows the path only when all three really arrive at the same call site; ten implementations of which one reaches that site cost nothing.

**Full explanation.** A call is a wall for the optimizer: C2 cannot see what the callee does with an argument. After inlining, escape analysis, null-check and range-check elimination and loop optimizations work across what was a call. In the lab, an object passed to an inlined method was never allocated, while the same object passed to a method kept out of line was allocated on every iteration [Lab: EscapeAnalysisTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s03/EscapeAnalysisTest.java) ([08 §3](08-jvm-memory-and-class-loading.md#3-allocation-tlabs-escape-analysis-and-scalar-replacement)). C2 inlines a callee up to `MaxInlineSize` (35) bytes of bytecode at an ordinary site and up to `FreqInlineSize` (325) at a frequent one, at most `MaxInlineLevel` (15) levels deep [Src: HotSpot jdk-25-ga, bytecodeInfo.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/opto/bytecodeInfo.cpp) [Src: HotSpot jdk-25-ga, c2_globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/opto/c2_globals.hpp).

`invokevirtual` and `invokeinterface` pick the method from the receiver's class through dispatch tables ([01 §8](01-java-oop-fundamentals.md#8-polymorphism-overloading-overriding-and-dispatch)). To inline anyway, HotSpot uses two sources of knowledge [Src: HotSpot jdk-25-ga, doCall.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/opto/doCall.cpp):

| What HotSpot knows | What C2 compiles | When the assumption breaks |
|---|---|---|
| Class hierarchy analysis: only one loaded class implements the method | a direct, inlined call, with a recorded dependency | loading a second implementation invalidates the compiled code at once |
| Type profile: one receiver class at this site | class check, inlined method, uncommon trap (`class_check`) | the trap fires, the code is recompiled |
| Type profile: two classes | two checks, both inlined, trap (`bimorphic`) for a third | the trap fires, the code is recompiled |
| More classes than the profile holds (`TypeProfileWidth` 2), none above 90% | a virtual call through the table | nothing to break: this is the slow, general code |
| More classes, one with at least 90% of the calls | that class inlined behind a check, the rest by a virtual call | — |

Rows: [Src: HotSpot jdk-25-ga, doCall.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/opto/doCall.cpp) [Src: HotSpot jdk-25-ga, globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/globals.hpp) [Src: HotSpot jdk-25-ga, c2_globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/opto/c2_globals.hpp) [Src: HotSpot jdk-25-ga, dependencies.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/code/dependencies.hpp).

The lab shows the three profile cases at one call site, `shape.area()` in a loop, with all three classes loaded in every run so that only the profile differs: one class seen gave `inline (hot)` of `Circle.area`; two gave `inline (hot)` of both; three in equal shares gave `failed to inline: virtual call` [Lab: DevirtualizationTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s02/DevirtualizationTest.java). For class hierarchy analysis, a hot caller of a non-`final` method with no loaded subclass inlined it, and loading a subclass, without calling it, invalidated the caller's C2 code [Lab: DeoptimizationTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s02/DeoptimizationTest.java).

So the payment story is about the *site*: while every order went through the one calculator, the call was inlined; with three markets sharing the loop in comparable proportions, it became a table dispatch, and every optimization that the inlined body allowed went with it. The cost is per call, so it appears as CPU under load, not as errors ([§2](#2-what-the-jit-does-inlining-devirtualization-intrinsics-and-deoptimization) Failure modes).

**Follow-ups an interviewer will ask.**
- *How do you confirm a megamorphic site?* `-XX:+UnlockDiagnosticVMOptions -XX:+PrintInlining` on a staging run shows `failed to inline: virtual call` for it; in production, the site and its callees are hot in a CPU profile ([§6](#6-profiling-with-jdk-flight-recorder-and-mission-control)). Diagnostic options "are not supported", so keep them out of production command lines [Doc: java 25 man page, advanced options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-options-for-java).
- *Should I mark classes `final` so calls get inlined?* No: class hierarchy analysis already inlines a method with a single loaded implementation, `final` or not [Lab: DeoptimizationTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s02/DeoptimizationTest.java). Use `final` or a sealed hierarchy for the design, not for speed.
- *What can you do about a hot megamorphic site?* Measure first ([§4](#4-microbenchmarking-with-jmh-and-why-naive-timing-lies)). If it matters, keep each site's population uniform, for example by grouping work by type so each loop sees one class, or by moving the type decision out of the hot loop. Raising `TypeProfileWidth` or inlining flags is not the fix: larger compiled methods fill the code cache faster ([Q10.05](#q10-05)).
- *Does C1 devirtualize too?* Only from the class hierarchy: C1 inlines a virtual call when class hierarchy analysis finds a single target (recording the same kind of dependency) or the call binds statically, and prints `failed to inline: no static binding` for the rest [Src: HotSpot jdk-25-ga, c1_GraphBuilder.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/c1/c1_GraphBuilder.cpp). Using the receiver-type profile is C2's [Src: HotSpot jdk-25-ga, doCall.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/opto/doCall.cpp).

**Trap to avoid.** "Interfaces and virtual calls are slow." A call site that sees one or two classes compiles to a class check plus inlined code; only a site that genuinely sees many is a dispatch.

</details>

<a id="q10-04"></a>
### Q10.04 · Bug hunt · A hot method gets slower every time a rare error path runs: find the deoptimization

A pricing service calls `rateFor` millions of times an hour. A few times a minute a client sends an unknown tier, and the code "handles" it below. The service's start script contains `-XX:-OmitStackTraceInFastThrow`, added last year "so every exception in the logs has its stack trace". Latency graphs show a small spike on the pricing path at each unknown tier, and the spikes do not fade with uptime. Find the bug.

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m10/outputs/Q10_04.java
    // The code under review: an unknown tier is "handled" by catching the exception the array access throws.
    static int rateFor(int tier) {
        try {
            return RATE_BY_TIER[tier];
        } catch (ArrayIndexOutOfBoundsException unknownTier) {
            lastError = unknownTier; // kept for the error log
            return DEFAULT_RATE;
        }
    }
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** The unknown tier is handled by an *implicit* exception, the `ArrayIndexOutOfBoundsException` that the array access throws. In C2 code that throw is an uncommon trap: the frame is deoptimized and the call finishes in the interpreter. With the default flags C2 stops trapping after the first recompilation and throws a preallocated exception instead, which has no stack trace. With `-XX:-OmitStackTraceInFastThrow` that shortcut is forbidden, so HotSpot keeps the compiled code and traps with action `none` on *every* throw. Every unknown tier pays a deoptimization, for the life of the JVM. Fix the code: check the index explicitly, so the rare case is an ordinary branch.

**Full explanation.** Follow the rare call through C2, using [§2](#2-what-the-jit-does-inlining-devirtualization-intrinsics-and-deoptimization)'s vocabulary.

1. While no unknown tier has arrived, C2 compiles the bounds check of `RATE_BY_TIER[tier]` with an uncommon trap on the failing side: the profile says it never fails.
2. The first unknown tier fires that trap (reason `range_check`); the compiled method is made not entrant and recompiled.
3. In the new compilation the throw is "hot": the method has a local handler and the reason has trapped in it before [Src: HotSpot jdk-25-ga, graphKit.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/opto/graphKit.cpp). Two paths remain. If the method may omit stack traces, C2 throws a preallocated `ArrayIndexOutOfBoundsException` inside compiled code and clears its message: fast, but the exception carries nothing. If it may not, and `-XX:-OmitStackTraceInFastThrow` is exactly what says so [Src: HotSpot jdk-25-ga, ciMethod.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/ci/ciMethod.cpp), C2 emits a trap with `Action_none`, under the source comment "We cannot afford to take too many traps here. Suffer in the interpreter instead." [Src: HotSpot jdk-25-ga, graphKit.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/opto/graphKit.cpp).
4. `Action_none` means "just interpret, do not invalidate nmethod" [Src: HotSpot jdk-25-ga, deoptimization.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/deoptimization.hpp). The code is never recompiled, so the trap stays, and every unknown tier pays for a deoptimization: the compiled frame, plus the frames of every method inlined into it, rebuilt as interpreter frames, and the rest of the call run in the interpreter. The usual brakes on repeated deoptimization ([§2](#2-what-the-jit-does-inlining-devirtualization-intrinsics-and-deoptimization)) limit recompilations, and here nothing recompiles.

The lab runs `rateFor` hot in 12 rounds of 200,000 calls, each followed by one unknown tier. With `-XX:-OmitStackTraceInFastThrow`, one run logged a trap per unknown tier: the first `range_check make_not_entrant`, the next eleven `range_check none`, all from the same compiled code; every logged exception had its two frames and its message. With the default flags, the first unknown tier trapped once, the recompiled code never trapped again, and from the second round on the logged exception had `0 frames, message null` (2026-12-14) [Lab: Q10OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/outputs/Q10OutputsTest.java). The test asserts at least 10 traps of reason `range_check` with at least 9 of action `none` for the first case, and for the second at most 3 traps and an empty last trace; both passed in 3 of 3 runs and under CPU load.

That is the trade the flag makes, and why it gets turned off: the default saves the trap but logs a bare exception with no message and no frames, which is the "exception without a stack trace" that [06 §4](06-java-exceptions-strings-io.md#4-custom-exceptions-the-cost-of-stack-traces-and-the-jvms-errors) explains from the exception side. Neither setting fixes the code. An expected condition (an unknown tier) handled by catching a JVM-thrown exception pays either in deoptimizations or in useless logs, plus the exception's own cost ([Q06.11](06-java-exceptions-strings-io.md#q06-11)).

How you would find it without reading the code first: the evidence is the trap count. `-Xlog:deoptimization=debug` in staging, or the `jdk.Deoptimization` events of a continuous flight recording in production (enabled in the default settings [Src: JDK 25, default.jfc](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.jfr/share/conf/jfr/default.jfc)), show the same method and bytecode index again and again, with reason `range_check` (or `null_check`, `class_check`, `div0_check` for the other implicit exceptions) and action `none`, at the rate of the rare event. `made not entrant` lines do not help here, because the code is never retired.

The fix: make the rare case a branch. An explicit check compiles to an ordinary test; C2 may still bet that it is never true and trap once, but then the profile records the branch, and the next compilation contains real code for it.

**Code.** The approach: keep the behavior (the default rate for an unknown tier) and remove the exception, then prove the difference with the trap log rather than a timing.

1. Replace the `try`/`catch` with a bounds check that returns the default rate.
2. Run both versions hot in a fresh JVM with `-XX:-OmitStackTraceInFastThrow -Xlog:deoptimization=debug`.
3. Count the uncommon traps per method, and check that both versions return the same sum.

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m10/outputs/Q10_04.java
    // The fix: the unknown tier is an ordinary, explicit branch.
    static int rateForChecked(int tier) {
        if (tier < 0 || tier >= RATE_BY_TIER.length) {
            return DEFAULT_RATE;
        }
        return RATE_BY_TIER[tier];
    }
```

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m10/outputs/Q10OutputsTest.java
    @Test
    @DisplayName("Q10.04 · the fix deoptimizes at most once for the rare branch and returns the same results")
    void q10_04_fixTrapsAtMostOnce() throws Exception {
        List<String> fixed = runQ04("fixed", "rateForChecked", concat(FULL_TRACES, TRAP_LOG));
        List<String> review = runQ04("review", "rateFor", FULL_TRACES);

        assertThat(UncommonTrap.inMethod(fixed, Q04 + ".rateForChecked")).hasSizeLessThanOrEqualTo(1);
        assertThat(sumLine(fixed)).isEqualTo(sumLine(review));
    }
```

In the manual run, the fixed version trapped once, at the first unknown tier, with reason `unstable_fused_if` (HotSpot's reason when "two ifs that had each one untaken branch" were fused and one is now taken [Src: HotSpot jdk-25-ga, deoptimization.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/deoptimization.hpp)), was recompiled, and never trapped again.

**Follow-ups an interviewer will ask.**
- *So should we keep `-XX:-OmitStackTraceInFastThrow` off in production?* The flag is a diagnosis aid. With it, every hot implicit exception in code that catches it becomes a deoptimization; without it, the repeated occurrences lose their traces. The durable answer is not to rely on implicit exceptions for expected cases: check for `null`, bounds and types explicitly, and let implicit exceptions mean bugs. While investigating a bug, turning the flag off for a while is reasonable ([06 §4](06-java-exceptions-strings-io.md#4-custom-exceptions-the-cost-of-stack-traces-and-the-jvms-errors)).
- *Does the same happen with an exception I throw myself, `throw new UnknownTierException()`?* Not through this path. The preallocated instances and the `Action_none` choice are for the implicit exceptions C2 raises itself: `NullPointerException`, `ArithmeticException`, `ArrayIndexOutOfBoundsException`, `ClassCastException` and `ArrayStoreException` [Src: HotSpot jdk-25-ga, graphKit.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/opto/graphKit.cpp). An explicit `throw` still costs the stack-trace capture on every throw ([Q06.11](06-java-exceptions-strings-io.md#q06-11)).
- *Why does the first unknown tier always cost a trap, even in the fixed version?* C2 compiles what the profile says happened, and before the first unknown tier the profile says "never". One trap and a recompilation is the designed price; it becomes a problem only when it repeats ([§2](#2-what-the-jit-does-inlining-devirtualization-intrinsics-and-deoptimization) Failure modes).
- *How would a production profile show it?* As time in the interpreter and in deoptimization for a method that should be compiled, and as many `jdk.Deoptimization` events for one method and bytecode index in the recording ([§6](#6-profiling-with-jdk-flight-recorder-and-mission-control)).

**Trap to avoid.** Looking for "made not entrant" lines or a recompilation storm. With action `none` the compiled code is never retired, so the compilation log looks healthy; only the trap log or the JFR deoptimization events show the problem.

</details>

<a id="q10-05"></a>
### Q10.05 · Concept · The code cache: what it holds, segmented code cache, and what happens when it fills

What is HotSpot's code cache, how is it organized since Java 9, how big is it by default, and what happens to a running service when it fills?

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** The code cache is a native memory area, outside the heap, that holds the machine code the JVM runs: JIT-compiled methods, the interpreter's generated code, adapters and stubs. Since Java 9 it is split into three code heaps (non-method code, profiled code from tiers 2 and 3, non-profiled code from tiers 1 and 4) so short-lived and long-lived code do not fragment each other. With tiered compilation it reserves 240 MB by default. When it fills, the JVM prints a warning and stops compiling: existing compiled code keeps running, but every method that becomes hot afterwards stays slow, so throughput erodes quietly instead of failing.

**Full explanation.** HotSpot calls a compiled method an *nmethod*; the code cache stores nmethods together with the interpreter, the adapters between interpreted and compiled calling conventions, and runtime stubs [Src: HotSpot jdk-25-ga, codeCache.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/code/codeCache.hpp). It is one of the JVM's native areas ([08 §1](08-jvm-memory-and-class-loading.md#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory)), so `-Xmx` does not bound it, and Native Memory Tracking reports it as `Code` ([§10](#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)).

**Segmentation.** JEP 197 split the cache into three heaps: non-method code (compiler buffers, the interpreter), profiled nmethods (tiers 2 and 3, which live briefly because they are replaced by tier 4) and non-profiled nmethods (tiers 1 and 4, long-lived) [Doc: JEP 197](https://openjdk.org/jeps/197). The man page gives the default maximum as 240 MB with tiered compilation and 48 MB without, and enables segmentation by default when tiered compilation is on and the reserved size is at least 240 MB [Doc: java 25 man page, advanced JIT options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-jit-compiler-options-for-java). In the lab, the default JVM reserved 251,662,336 bytes and `-XX:+PrintCodeCache` listed the three heaps; with `-XX:TieredStopAtLevel=1` it reserved 48 MiB in a single heap [Lab: CodeCacheTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s01/CodeCacheTest.java).

**What stays and what leaves.** Code that is replaced by a higher tier or loses a speculation is made not entrant ([Q10.02](#q10-02)) and its space is reclaimed later [Src: HotSpot jdk-25-ga, nmethod.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/code/nmethod.cpp). With `-XX:+UseCodeCacheFlushing`, the default, the JVM also unloads cold compiled code when space runs short [Src: HotSpot jdk-25-ga, codeCache.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/code/codeCache.cpp).

**When it fills.** An allocation in the cache fails, HotSpot disables compilation, logs "Code cache is full - disabling compilation" and prints "CodeCache is full. Compiler has been disabled." with the flag to raise; with segmentation the message names the heap, for example "CodeHeap 'non-profiled nmethods' is full" [Src: HotSpot jdk-25-ga, compileBroker.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compileBroker.cpp) [Src: HotSpot jdk-25-ga, codeCache.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/code/codeCache.cpp). If flushing frees enough, the compiler restarts and a `jdk.JITRestart` event is recorded; if all compiled code is in use, it stays off. In the lab, generated classes kept hot filled a 3 MB cache in about three seconds; the JVM printed both warnings, and its summary ended with `Compilation: disabled (not enough contiguous free space left), stopped_count=1, restarted_count=0` [Lab: CodeCacheTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s01/CodeCacheTest.java). The service does not crash. The methods compiled late are the ones that suffer: rarely used features, error paths and peak-only code stay in the interpreter, which in the lab was about ten times slower on a simple loop [Lab: TieredCompilationTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s01/TieredCompilationTest.java).

**Evidence and sizing.** `jcmd <pid> Compiler.codecache` prints the layout and use per heap and whether compilation is enabled [Doc: jcmd 25 man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html); the JFR event `jdk.CodeCacheFull` is in the default settings [Src: JDK 25, default.jfc](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.jfr/share/conf/jfr/default.jfc). Size it from the measured `max_used` across a full business cycle, with headroom, and only if the default is not enough. [§1](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation)'s Production scenario is the incident: an old `-XX:ReservedCodeCacheSize=64m` meeting a framework upgrade.

**Follow-ups an interviewer will ask.**
- *Does a full code cache throw an `OutOfMemoryError`?* No. Compilation is disabled with a warning, and the program continues at whatever level each method has reached [Src: HotSpot jdk-25-ga, compileBroker.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compileBroker.cpp) [Lab: CodeCacheTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s01/CodeCacheTest.java). The `OutOfMemoryError` kinds are [§9](#9-outofmemoryerror-kinds-and-what-each-one-means)'s.
- *Can a smaller code cache be a good idea?* For a short-lived tool or a tiny container, perhaps, with a measurement. Below 240 MB the cache is also no longer segmented [Doc: java 25 man page, advanced JIT options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-jit-compiler-options-for-java), and raising inlining limits or generating more classes needs more space, not less.
- *What fills it faster than expected?* Generated code (proxies, template engines, serializers, scripting), larger inlining limits, and C2 code made from large methods. Each nmethod is a copy, so code inlined into many callers is stored many times ([Q10.03](#q10-03)).

**Trap to avoid.** Treating the code cache as part of the heap, or a full cache as a crash. It is native memory counted against the container limit, and a full cache shows up as slowly falling throughput with a single warning line at the moment it happened.

</details>

<a id="q10-06"></a>
### Q10.06 · Concept · Warm-up: why the first requests after a deploy are slow, and the options (warm-up traffic, readiness, AOT cache profiles)

A service is fast an hour after a deploy, but its first requests are several times slower. What is happening inside the JVM during those first requests, and what can a team do about it? Compare warm-up traffic, readiness gating and the profiles in Java 25's ahead-of-time cache.

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** A new JVM starts with empty counters, no profiles and no compiled code. The first requests run the request path in the interpreter and in C1's profiling code, load and link the request-path classes, and compete for CPU with the compiler threads that are turning hot methods into C2 code. That is **warm-up**, different from **start-up** (the work before the service can answer at all). The options: send realistic synthetic requests before the pod is marked ready, so users never meet the cold JVM; ramp real traffic onto new pods; give start-up enough CPU; and in Java 25, ship an AOT cache trained on a representative workload, which removes class loading and linking and stores method profiles so the JIT starts from them.

**Full explanation.** What warm-up spends its time on is [§1](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation) and [§2](#2-what-the-jit-does-inlining-devirtualization-intrinsics-and-deoptimization): methods cross invocation thresholds, wait in compile queues, run at tier 3 while C1's code collects the profile, and reach C2 only after that [Src: HotSpot jdk-25-ga, compilationPolicy.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compilationPolicy.hpp). Compiler threads need CPU at the moment the first requests do: a JVM limited to one processor still runs two of them [Lab: CompilerThreadsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s01/CompilerThreadsTest.java). Request-path classes that no start-up code touched are loaded and linked on the first request, and each lambda call site is bootstrapped on its first execution ([05 §2](05-java-lambdas-streams-optional.md#2-how-lambdas-compile-and-capture-invokedynamic-and-effectively-final)). JEP 515 states the general point: "the wall-clock time for warmup can be short when enough hardware resources" are available, because JIT work "is inherently parallel" [Doc: JEP 515](https://openjdk.org/jeps/515).

The options, and what each one moves:

| Option | What it changes | What it does not change |
|---|---|---|
| Warm-up traffic before readiness | users meet compiled code; the cost is paid before the pod takes traffic | the CPU cost; a narrow warm-up teaches the wrong profile ([§2](#2-what-the-jit-does-inlining-devirtualization-intrinsics-and-deoptimization)) |
| Traffic ramp for new pods | the cold period serves fewer requests | nothing inside the JVM |
| CPU headroom during start-up | compiler and request threads stop queueing behind each other | the amount of work |
| AOT cache with profiles (Java 25) | classes come loaded and linked; hot methods skip the profiling tier | compilation itself: each JVM still compiles its hot methods |
| `-XX:TieredStopAtLevel=1` | less compilation work | gives up C2 for the life of the JVM: not a warm-up fix |

Rows: warm-up and profile [Lab: DeoptimizationTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s02/DeoptimizationTest.java); AOT cache [Doc: JEP 483](https://openjdk.org/jeps/483) [Doc: JEP 515](https://openjdk.org/jeps/515) [Lab: AotProfileTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s03/AotProfileTest.java); `TieredStopAtLevel` [Src: HotSpot jdk-25-ga, compilationPolicy.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compilationPolicy.hpp); readiness, probes and traffic shifting are [49](49-containers-kubernetes-and-aws.md)'s.

**Warm-up traffic** works only if it looks like production. A warm-up that calls one endpoint with one kind of payload compiles code that bets on that mix, and the first real request of another kind costs an uncommon trap, a stretch in the interpreter and a recompilation [Lab: DeoptimizationTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s02/DeoptimizationTest.java) [Lab: DevirtualizationTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s02/DevirtualizationTest.java). It also must not write real data, which usually means read-only endpoints or a test tenant.

**The AOT cache's profiles** (JEP 515, final in 25) let "the JIT compiler generate native code immediately upon application startup, rather than having to wait for profiles to be collected"; profiling continues, since production "can diverge from what was observed in training" [Doc: JEP 515](https://openjdk.org/jeps/515). In the lab, a hot method compiled first at tier 3 in a cold JVM was compiled first at tier 2, never at tier 3, with a cache trained on the same program [Lab: AotProfileTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s03/AotProfileTest.java). The cache does not hold compiled code in Java 25 ([Q10.07](#q10-07)), so the first requests still wait for compilation, only less.

**Follow-ups an interviewer will ask.**
- *How do you prove the slowness is warm-up?* Plot p99 and CPU by pod age: pods older than a few minutes should be normal. On a new pod during the slow period, `jcmd <pid> Compiler.queue` shows a long queue [Doc: jcmd 25 man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html). Lazily filled connection pools and caches also depend on pod age, so check them with the same breakdown ([§3](#3-warm-up-and-start-up-class-data-sharing-and-the-ahead-of-time-cache) Production scenario).
- *Why not warm up inside the application, before it opens its port?* That is the same idea, run by the service itself: call the main code paths a few thousand times against stubs or a test tenant, then report ready. The risk is a warm-up that diverges from real traffic as the code evolves.
- *Does a GraalVM native image remove warm-up?* It starts with compiled code and "no warmup" [Doc: GraalVM Native Image, README.md](https://github.com/oracle/graal/blob/master/docs/reference-manual/native-image/README.md), but without run-time profile-guided compilation unless a profile-guided build supplies one ([Q10.07](#q10-07); packaging is [21](21-spring-boot-actuator-and-operations.md)'s).

**Trap to avoid.** Marking the pod ready as soon as the port answers and calling the slow minute "normal". Readiness is the switch that decides who pays for warm-up: the pod, or the users.

</details>

<a id="q10-07"></a>
### Q10.07 · Difference · CDS vs AppCDS vs dynamic archives vs the AOT cache vs a GraalVM native image

Five techniques promise faster start-up for Java services. What does each store, how is it created, what does it save, and what does it cost or require?

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** All but the last are HotSpot features built on one idea: do some class-loading work once, store it in a file, and map that file at every start. The **default CDS archive** ships with the JDK and holds about 1,300 JDK classes already parsed. **AppCDS** extends archives to application classes. A **dynamic archive** is a layer of application classes written at the end of a run on top of the default archive. The **AOT cache** (Java 24 and 25) stores classes already loaded *and linked*, and since 25 also method profiles, made by a training run. A **GraalVM native image** is a different product: a closed-world, ahead-of-time compiled executable that starts in milliseconds without a JVM and without run-time class loading.

**Full explanation.**

| | Default CDS | AppCDS (static) | Dynamic archive | AOT cache | GraalVM Native Image |
|---|---|---|---|---|---|
| Since | Java 12 (JEP 341) | Java 10 (JEP 310) | Java 13 (JEP 350) | Java 24 (JEP 483); 25 adds JEPs 514 and 515 | separate product |
| Stores | ~1,300 JDK classes, parsed | JDK and application classes from a class list, parsed | application classes not in the base archive, parsed | classes loaded and linked, `invokedynamic` resolved; method profiles in 25 | the whole program compiled to machine code |
| Created by | the JDK build | `-XX:DumpLoadedClassList`, then `-Xshare:dump` | `-XX:ArchiveClassesAtExit` (or `jcmd VM.cds`) | a training run: `-XX:AOTCacheOutput`, or `AOTMode=record` then `create` | the `native-image` builder |
| Used with | nothing (on by default) | `-XX:SharedArchiveFile` | `-XX:SharedArchiveFile` | `-XX:AOTCache` | runs as its own executable |
| Saves | parsing JDK classes | parsing application classes | parsing application classes | parsing, loading, linking; the first profiling | start-up and warm-up |
| Requires | `-Xshare` not `off` | the dump-time class path equal to, or a prefix of, the run's; no non-empty directories; JARs not modified since | the same class-path rules, and the same base archive (CRC checked) | same JDK, OS and architecture; same class path of JARs; same module options; compressed-pointer mode | closed world: no classes added at run time; configuration for reflection and similar |

Rows: default CDS [Doc: JEP 341](https://openjdk.org/jeps/341) [Doc: java 25 man page, Using CDS archives](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#using-cds-archives); AppCDS and the creation commands [Doc: JEP 310](https://openjdk.org/jeps/310) [Doc: java 25 man page, Manually Creating CDS Archives](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#manually-creating-cds-archives); class-path rules [Doc: java 25 man page, restrictions on class path and module path](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#restrictions-on-class-path-and-module-path); dynamic archives [Doc: JEP 350](https://openjdk.org/jeps/350); AOT cache [Doc: JEP 483](https://openjdk.org/jeps/483) [Doc: JEP 514](https://openjdk.org/jeps/514) [Doc: JEP 515](https://openjdk.org/jeps/515) [Doc: java 25 man page, Ahead-of-Time Cache](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#ahead-of-time-cache); compressed pointers [Lab: AotCacheTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s03/AotCacheTest.java); native image [Doc: GraalVM Native Image, NativeImageBasics.md](https://github.com/oracle/graal/blob/master/docs/reference-manual/native-image/NativeImageBasics.md).

The four HotSpot techniques are steps of one mechanism, each removing more of the per-start work that JEP 483 lists: scanning and parsing class files, loading and linking them, and with profiles the first profiling [Doc: JEP 483](https://openjdk.org/jeps/483). The lab measured one small program in three modes: with sharing off, 0 of 895 class loads came from an archive; with the default archive, 843 of 882; with an AOT cache, all 945, the application's own classes and lambdas included. The whole run took a median of 101, 62 and 34 ms (wall time, 7 runs each, 2026-12-11, 4 CPUs; the tests assert only where classes come from) [Lab: CdsArchiveTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s03/CdsArchiveTest.java) [Lab: AotCacheTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s03/AotCacheTest.java). For new work the man page points past dynamic archives: "If the full set of CDS/AOT optimizations are desired, consider using the AOT cache" [Doc: java 25 man page, Using CDS archives](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#using-cds-archives).

None of the HotSpot techniques stores compiled code in Java 25: the production JVM still compiles every hot method itself. Storing code in the cache is for later releases ([§3](#3-warm-up-and-start-up-class-data-sharing-and-the-ahead-of-time-cache) Version notes). A native image is the opposite choice: everything is compiled before the program runs, under a "closed-world assumption" where "no new elements can be added at run time, for example, through class loading" [Doc: GraalVM Native Image, NativeImageBasics.md](https://github.com/oracle/graal/blob/master/docs/reference-manual/native-image/NativeImageBasics.md), and peak throughput depends on a profile-guided build because there is no run-time profile [Doc: GraalVM Native Image, OptimizationsAndPerformance.md](https://github.com/oracle/graal/blob/master/docs/reference-manual/native-image/OptimizationsAndPerformance.md). Building a Spring Boot application that way is [21](21-spring-boot-actuator-and-operations.md)'s subject.

**Follow-ups an interviewer will ask.**
- *What happens if the cache does not match the run?* With the default `-XX:AOTMode=auto` the JVM prints the reason and continues without it; in the lab such a run loaded no class from any archive, not even the default CDS archive, so a stale cache is worse than no cache [Lab: AotCacheTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s03/AotCacheTest.java). `-XX:AOTMode=on` makes the mismatch fatal, which is the check to run in CI [Doc: java 25 man page, Ahead-of-Time Cache](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#ahead-of-time-cache).
- *Can the cache be shared across JDK updates or application releases?* No: it is valid only for the same JDK release, OS and architecture, and a class path whose JARs have not changed since training [Doc: JEP 483](https://openjdk.org/jeps/483). Build it in the same pipeline step as the image.
- *Which would you pick for a long-running service on Java 25?* The AOT cache, trained on a representative workload, with CDS left on as its fallback, because it keeps the JVM's profile-guided C2. A native image when start-up and memory dominate (short-lived functions, very fast scaling) and the application fits the closed world.

**Trap to avoid.** "The AOT cache compiles Java ahead of time." In Java 25 it stores loaded and linked classes and profiles; the name and the experimental `jaotc` of Java 9 to 16 invite the confusion ([§3](#3-warm-up-and-start-up-class-data-sharing-and-the-ahead-of-time-cache)).

</details>

<a id="q10-08"></a>
### Q10.08 · Production scenario · Start-up takes 40 s on 1-CPU pods and the probe restarts the pod in a loop: what the JVM side can fix
<!-- ledger: architect-md-08-12 -->

*As the interviewer frames it:* "A Spring Boot service starts in 8 s on developer laptops. In Kubernetes, with `limits.cpu: 1`, it takes about 40 s, and before it finishes, the liveness probe fails and the kubelet restarts the container. The pods are in a restart loop and never serve traffic. Logs show nothing unusual, just the start-up lines and then a restart. What do you look at on the JVM side, and what do you change? How do a startup probe, AppCDS or a native image help?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Two problems are stacked. The restart loop is a probe configuration bug: a liveness probe must not judge a container that has not finished starting, and that is what a startup probe is for ([49](49-containers-kubernetes-and-aws.md)). The 40 s is CPU starvation: on one CPU the JVM runs the main thread's class loading and framework wiring, two JIT compiler threads and a single-threaded collector, all queueing for one processor that the laptop's eight cores hid. On the JVM side, confirm with evidence (CPU throttling, a flight recording of the start, class-load counts), then cut the work: an AOT cache trained in the image build (or a CDS archive), more CPU during start-up, and a collector chosen on purpose. A native image removes most of the start-up but changes the build and the run-time model ([21](21-spring-boot-actuator-and-operations.md)).

**Full explanation.** *What the symptoms say.* The same code starts five times faster on a laptop, and nothing is logged as failing. That points at resources, not at a bug: the work is the same, there is less CPU to do it. "Restarted before it finished" means no amount of waiting helps, because each restart starts cold again.

*Hypotheses, ranked.*

1. **CPU starvation and throttling.** With container support, the JVM sizes itself from the CPU limit: one processor [Src: HotSpot jdk-25-ga, cgroupUtil_linux.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/os/linux/cgroupUtil_linux.cpp) ([§10](#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)). It still starts two compiler threads [Lab: CompilerThreadsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s01/CompilerThreadsTest.java), and they are busiest exactly during start-up; the CFS quota then throttles the whole process for the rest of each period once the threads together use up the CPU allowance ([§11](#11-a-troubleshooting-playbook-cpu-spikes-slow-leaks-and-peak-hour-oom)). Start-up is mostly single-threaded framework work, so it is the main thread that waits.
2. **Too much class-loading work per start.** A framework service loads tens of thousands of classes; JEP 483 counts about 21,000 for Spring PetClinic [Doc: JEP 483](https://openjdk.org/jeps/483). Without an application archive, each start reads, parses, verifies and links them all ([§3](#3-warm-up-and-start-up-class-data-sharing-and-the-ahead-of-time-cache)).
3. **The JVM's ergonomics changed with the pod size.** One processor fails the server-class test, so with no collector flag the JVM runs Serial instead of G1 [Lab: CollectorSelectionTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s04/CollectorSelectionTest.java); with a small heap, start-up allocation can also mean many collections. That incident is [09 §8](09-jvm-garbage-collection.md#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)'s; here it is one contributor to check.
4. **Something blocking, not computing.** A remote configuration server, a database migration, DNS: a start that waits on I/O is slow on any CPU. The laptop comparison makes this less likely, but a thread dump rules it out in seconds.

*Evidence that confirms each.*

- The JVM's own boot is not the problem: `-Xlog:startuptime` times it, and in the lab "Create VM" took about 20 ms (one run, 2026-12-14; the test asserts under one second) [Lab: Q10OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/outputs/Q10OutputsTest.java). The 40 s is spent after `main` starts.
- Throttling: the container's `cpu.stat` shows `nr_throttled` and `throttled_usec` growing during the start [Doc: Linux kernel, Control Group v2](https://github.com/torvalds/linux/blob/master/Documentation/admin-guide/cgroup-v2.rst).
- Where the time goes: start the JVM with a flight recording (`-XX:StartFlightRecording`, [§6](#6-profiling-with-jdk-flight-recorder-and-mission-control)) and read the CPU samples and the class-loading and compilation events of the first 40 s; two or three thread dumps during the start show the main thread either computing (class loading, bean creation) or waiting on a socket ([§7](#7-thread-dumps-states-deadlocks-and-contention)). The pod must stay alive long enough to capture them, so relax the probe first.
- Class loading: `-Xlog:class+load` to a file gives the count and the source of each class; no `shared objects file` beyond the JDK's means no application archive is in use [Lab: CdsArchiveTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s03/CdsArchiveTest.java).
- Ergonomics: the first line of the GC log names the collector, and `-XX:+PrintFlagsFinal` shows `{ergonomic}` choices ([09 §8](09-jvm-garbage-collection.md#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)).

*Fix, in order.*

1. **Stop the loop.** Add a startup probe whose `failureThreshold × periodSeconds` covers the worst measured start, so liveness checks begin only after it succeeds; the probe types are [49](49-containers-kubernetes-and-aws.md)'s. This alone turns a crash loop into a slow but working rollout.
2. **Ship an AOT cache** built in the image build with the production JDK, class path (JAR files only) and JVM options, and run with `-XX:AOTCache`; Java 25 also stores profiles, which shortens warm-up after the start [Doc: JEP 483](https://openjdk.org/jeps/483) [Doc: JEP 515](https://openjdk.org/jeps/515) [Lab: AotCacheTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s03/AotCacheTest.java). This is the modern form of the "AppCDS" in the question; on Java 21 and older, a dynamic CDS archive is the equivalent. JEP 483 reports Spring PetClinic going from 4.486 s to 2.604 s. Spring Boot documents a training run that exits after the context refreshes ([§3](#3-warm-up-and-start-up-class-data-sharing-and-the-ahead-of-time-cache) Framework vs language; [21](21-spring-boot-actuator-and-operations.md)). Add a CI step with `-XX:AOTMode=on` so a cache the JVM would refuse fails the build instead of silently slowing every start [Lab: AotCacheTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s03/AotCacheTest.java).
3. **Give start-up the CPU it needs.** A limit of one CPU sized for steady-state traffic is too small for start-up and warm-up, when class loading, compilation and the first requests all want CPU at once ([§3](#3-warm-up-and-start-up-class-data-sharing-and-the-ahead-of-time-cache) Failure modes). Raise the limit, or keep requests and limits apart so the pod can burst; the scheduling side is [49](49-containers-kubernetes-and-aws.md)'s.
4. **Choose the collector explicitly** (`-XX:+UseG1GC`, or Serial on purpose) and size the heap explicitly, so the pod size does not silently change them ([09 §8](09-jvm-garbage-collection.md#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)).
5. **Framework work** (lazy initialization, fewer auto-configurations, Boot's AOT processing) is [21](21-spring-boot-actuator-and-operations.md)'s and [20](20-spring-boot-autoconfiguration-and-config.md)'s; a **GraalVM native image** removes class loading and warm-up altogether, under a closed-world assumption that needs a separate build and reflection configuration [Doc: GraalVM Native Image, NativeImageBasics.md](https://github.com/oracle/graal/blob/master/docs/reference-manual/native-image/NativeImageBasics.md) ([Q10.07](#q10-07)).

Do not reach for `-XX:TieredStopAtLevel=1` to save compile time: it removes C2 for the life of the JVM, so the service starts a little faster and then runs slower all day ([§1](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation)).

*Prevention and monitoring.* Record time-to-ready per deploy and per pod size as a release metric; alert on container restarts during rollouts; test start-up in CI with the production CPU limit (a container run with the same quota), not on a laptop; and alert on `[aot]` error lines in start-up logs, which mean the cache was refused ([§3](#3-warm-up-and-start-up-class-data-sharing-and-the-ahead-of-time-cache)). Unlike [§3](#3-warm-up-and-start-up-class-data-sharing-and-the-ahead-of-time-cache)'s Production scenario, where pods start and then serve slowly, here they never start, so the first fix is the probe and the second is the amount of work per start.

**Follow-ups an interviewer will ask.**
- *Why not simply raise the liveness probe's initial delay to 60 s?* It works until the start gets slower again, and it also delays the detection of a pod that hangs later in its life for the same 60 s after every restart. A startup probe separates "still starting" from "stuck" ([49](49-containers-kubernetes-and-aws.md)).
- *Would `-XX:ActiveProcessorCount=4` help on a one-CPU pod?* It changes what the JVM *thinks* it has: the man page describes it as overriding the CPU count used to size thread pools such as the collector's and `ForkJoinPool`'s, and the collector choice follows the count too [Lab: CollectorSelectionTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s04/CollectorSelectionTest.java) [Doc: java 25 man page, advanced runtime options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-runtime-options-for-java). The quota stays one CPU, so more threads compete for the same time and throttling can get worse. Fix the CPU, then let the JVM size itself.
- *How much does an AOT cache save for a service like this?* It depends on how many classes it loads and how representative the training run is; the honest answer is to measure time-to-ready with and without it on the production CPU limit. JEP 483's PetClinic numbers are one data point, from one machine and one workload [Doc: JEP 483](https://openjdk.org/jeps/483).

**Trap to avoid.** Treating the restart loop and the slow start as one problem. Raising the probe timeout hides the 40 s; cutting the 40 s without fixing the probe leaves the next slow start to repeat the loop.

</details>


<a id="q10-09"></a>
### Q10.09 · Bug hunt · This `System.nanoTime()` loop "proves" a 40× speed-up: find what it really measured

A developer replaces a stream that sums 10,000 order-line amounts with an index loop and attaches this measurement to the pull request. On their laptop it printed `speed-up 40x`. The reviewer is not convinced. What did the program really measure, and how should the claim be tested instead?

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m10/outputs/Q10_09.java
    // The old version.
    static long sumWithStream(List<Integer> amounts) {
        return amounts.stream().mapToLong(Integer::longValue).sum();
    }

    // The "40x faster" rewrite.
    static long sumWithLoop(List<Integer> amounts) {
        long total = 0;
        for (int i = 0; i < amounts.size(); i++) {
            total += amounts.get(i);
        }
        return total;
    }

    // The code under review.
    static void review(List<Integer> amounts) {
        long start = System.nanoTime();
        long oldTotal = sumWithStream(amounts);
        long oldNanos = System.nanoTime() - start;

        start = System.nanoTime();
        sumWithLoop(amounts);
        long newNanos = System.nanoTime() - start;

        System.out.println("old total " + oldTotal + " in " + oldNanos + " ns");
        System.out.println("new in " + newNanos + " ns");
        System.out.println("speed-up " + oldNanos / newNanos + "x");
    }
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** It measured the order of the two calls, not the two algorithms. The stream version ran first, once, so its timing includes loading and linking the stream classes and the lambda behind `Integer::longValue`, running in the interpreter, and the JIT compiling its per-element methods while the clock ran. The loop ran second, also once, with none of that one-time cost and still mostly interpreted. Timing the *same* stream code twice in a row shows the same kind of "speed-up". A third defect is waiting: the new version's result is never used, so as soon as someone adds a warm-up loop, the JIT may delete the work being timed. The fix is a JMH benchmark, and then the question of whether the sum matters at all in a production profile.

**Full explanation.** Each timing is one call, at a moment chosen by the order of the statements. In the lab the program printed a speed-up between 14× and 16× in five runs (2026-12-14, 4 CPUs; the laptop's 40× is the same effect on another machine) [Lab: Q10OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/outputs/Q10OutputsTest.java). To see what the numbers were made of, the lab's `evidence` mode times each version twice, in the same order, and reads the JVM's class-loading counter around each timed call (code below):

| Timed call | Time (5 runs) | Classes loaded during the call |
|---|---|---|
| stream, first | 2.6–3.1 ms | 17 |
| stream, second | 0.19–0.22 ms | 0 |
| loop, first | 1.14–1.26 ms | 0 |
| loop, second | 1.11–1.15 ms | 0 |

Rows: manual runs of `Q10_09 evidence`, 2026-12-14, 4 CPUs; the test asserts only the last column (classes loaded by the first call, none by any later one) [Lab: Q10OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/outputs/Q10OutputsTest.java).

Three things happened that the source does not show.

1. **One-time class loading and linking.** The first stream call loaded 17 classes. A run with `-Xlog:class+load` listed them: `LongPipeline`, `ReduceOps$8ReducingSink` and the other pipeline classes, most of them read and parsed from the JDK's module image (`source: jrt:/java.base`) because the default CDS archive does not hold them, and the hidden class behind `Integer::longValue`, which the `invokedynamic` call site creates on its first execution ([05 §2](05-java-lambdas-streams-optional.md#2-how-lambdas-compile-and-capture-invokedynamic-and-effectively-final), [08 §4](08-jvm-memory-and-class-loading.md#4-class-loading-linking-and-initialization), [§3](#3-warm-up-and-start-up-class-data-sharing-and-the-ahead-of-time-cache)). The second call loaded nothing and took about a fifteenth of the time. Same code, same data: the "speed-up" of the review is mostly this.
2. **Compilation during the measurement.** With `-XX:+PrintCompilation`, one run showed the methods each element passes through in the stream version (the lambda's `applyAsLong`, `Integer::longValue`, `ReduceOps$8ReducingSink::accept`) compiled at tier 3, and `accept` at tier 4, during the first stream call; `ArrayList::get`, `Objects::checkIndex` and `Integer::intValue` were compiled during the first loop call ([§1](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation) reads such output). Each first call timed the interpreter plus the compiler catching up. In this run the second stream call was faster than either loop call: the order, not the algorithm, decided the winner.
3. **A discarded result.** `sumWithLoop(amounts);` throws its total away. In one interpreted call that changes nothing, but once the timing is wrapped in a loop to "warm up", C2 is free to remove a computation whose result is never used, and the new version then looks infinitely fast [Doc: JMHSample_08_DeadCode](https://github.com/openjdk/jmh/blob/1.37/jmh-samples/src/main/java/org/openjdk/jmh/samples/JMHSample_08_DeadCode.java).

Underneath all three, one call of a fast method is close to what the clock can resolve: `nanoTime` promises nanosecond precision, not nanosecond resolution [Src: JDK 25, System.java](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/System.java). Why each trap exists and how JMH defends against it is [§4](#4-microbenchmarking-with-jmh-and-why-naive-timing-lies)'s table; the round-by-round version of the same experiment is [§4](#4-microbenchmarking-with-jmh-and-why-naive-timing-lies)'s `NaiveTimingTest` [Lab: NaiveTimingTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s04/NaiveTimingTest.java).

The fix: measure both versions with JMH, as [Exercise 10.1](#ex10-1) does for this exact pair. Each version is a `@Benchmark` method that returns its sum; the list is built in a `@Setup` method of a `@State` object, with sizes from `@Param`; several forks, warm-up and measurement iterations; and `-prof gc` next to the time, because the likely real difference between a boxed stream and a loop is allocation, which [§4](#4-microbenchmarking-with-jmh-and-why-naive-timing-lies)'s `AllocationBenchmark` measures as bytes per operation [Lab: JmhRunTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s04/JmhRunTest.java). Then ask whether summing order lines shows up in a CPU profile of the service at all ([Q10.15](#q10-15)); if it does not, neither number matters.

**Code.** The evidence mode times each call the same way, but records the classes loaded around it:

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m10/outputs/Q10_09.java
    // The same calls, each version twice, with the classes loaded during each timed call.
    static void evidence(List<Integer> amounts) {
        ClassLoadingMXBean classes = ManagementFactory.getClassLoadingMXBean();
        classes.getTotalLoadedClassCount(); // load the bean's own classes before any timing
        measure("stream#1", classes, () -> sumWithStream(amounts));
        measure("stream#2", classes, () -> sumWithStream(amounts));
        measure("loop#1", classes, () -> sumWithLoop(amounts));
        measure("loop#2", classes, () -> sumWithLoop(amounts));
    }

    private static void measure(String label, ClassLoadingMXBean classes, LongSupplier call) {
        long loadedBefore = classes.getTotalLoadedClassCount();
        long start = System.nanoTime();
        long total = call.getAsLong();
        long nanos = System.nanoTime() - start;
        long loaded = classes.getTotalLoadedClassCount() - loadedBefore;
        System.out.println(label + " total=" + total + " nanos=" + nanos + " classes=" + loaded);
    }
```

**Follow-ups an interviewer will ask.**
- *What if I swap the order, or run each version 10,000 times first?* Swapping only moves the one-time costs to the other version, which proves the point but not the claim. A warm-up loop removes class loading and most compilation from the timing, but brings in the traps a hand-written loop cannot avoid: on-stack replacement of the timing loop, dead-code elimination of the unused result, and profiles from one version shaping the other in the same JVM ([§4](#4-microbenchmarking-with-jmh-and-why-naive-timing-lies)). Reinventing those defences is what JMH already is.
- *Is a stream really slower than a loop?* For a list of boxed `Integer`s, both versions unbox every element, and the stream adds pipeline objects per call; JMH with `-prof gc` answers how much each allocates, and time differences need forks and error bars before anyone acts on them [Lab: JmhRunTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s04/JmhRunTest.java). The design question, readability against a measured cost on a hot path, is [05 §6](05-java-lambdas-streams-optional.md#6-primitive-streams-flatmap-mapmulti-and-reduce-vs-collect)'s.
- *Could the first call be slow for reasons other than class loading?* Yes: a garbage collection or a descheduled thread can land in any single timing. That is why one timing proves nothing and why JMH reports a score with an error from many iterations and forks [Src: JMH 1.37, AbstractStatistics.java](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/util/AbstractStatistics.java).

**Trap to avoid.** Fixing the harness by adding a warm-up loop and keeping `nanoTime`. It removes the most visible error and keeps the subtle ones; the honest options are JMH or no number at all.

</details>

<a id="q10-10"></a>
### Q10.10 · Concept · How JMH makes a benchmark fair: forks, warm-up and measurement iterations, modes, state scopes and `Blackhole`

The team agrees to use JMH for the stream-versus-loop question of [Q10.09](#q10-09). A colleague asks what JMH actually does that a careful `nanoTime` loop does not. Explain forks, warm-up and measurement iterations, the benchmark modes, `@State` scopes and fixture levels, and the `Blackhole`, and say what the score and its error mean.

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** JMH generates the timing loop for you and controls everything around it. Each benchmark runs in fresh JVMs (**forks**), so one benchmark's profile cannot shape another's compiled code; in each fork, **warm-up iterations** run until the code is compiled and are thrown away, then **measurement iterations** are kept. The **mode** says what is reported: operations per time, time per operation, a distribution of sampled call times, or one cold call. Inputs live in **`@State`** objects, whose scope says which threads share them and whose `@Setup` methods run outside the timed region; results are returned or passed to a **`Blackhole`**, so the JIT cannot delete or precompute the work. The output is a mean with a **99.9% confidence interval**; overlapping intervals mean no difference was shown.

**Full explanation.** Each part answers one way a hand-written timer lies ([§4](#4-microbenchmarking-with-jmh-and-why-naive-timing-lies) explains the mechanism behind each):

- **Generated harness.** The annotation processor writes a stub per `@Benchmark` method that reads the clock once, calls the method in a loop until the iteration time is over, consumes each result and counts calls, then reads the clock again; per-call timer cost and resolution disappear into the iteration [Src: JMH 1.37, `DeadCodeBenchmark_returned_jmhTest` generated by the lab build](../labs/jvm/src/test/java/dev/interview/jvm/m10/s04/DeadCodeBenchmark.java). Because the stub calls the benchmark as an ordinary method, it is compiled as one, not through on-stack replacement of a loop in `main`.
- **Forks.** The defaults are 5 forks, 5 warm-up and 5 measurement iterations of 10 s each, 1 thread, `Throughput` mode [Src: JMH 1.37, Defaults.java](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/runner/Defaults.java); `@Fork`, `@Warmup` and `@Measurement` change them per class or per method, and command-line options override the annotations [Src: JMH 1.37, Fork.java](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/annotations/Fork.java). Forks also expose run-to-run variance: two JVMs can settle on different compiled shapes of the same code [Doc: JMHSample_13_RunToRun](https://github.com/openjdk/jmh/blob/1.37/jmh-samples/src/main/java/org/openjdk/jmh/samples/JMHSample_13_RunToRun.java). In the lab, two forks recorded two process IDs, neither the test JVM's [Lab: JmhRunTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s04/JmhRunTest.java).
- **Modes.** `Throughput` (operations per unit of time), `AverageTime` (time per operation), `SampleTime` (samples individual call times and reports percentiles), `SingleShotTime` (one call per iteration, for cold performance) [Src: JMH 1.37, Mode.java](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/annotations/Mode.java) [Src: JMH 1.37, SampleTimeResult.java](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/results/SampleTimeResult.java). `SingleShotTime` is the honest way to ask Q10.09's real question, "how slow is the first call?", because it measures exactly that, repeated across forks.
- **State and fixtures.** `Scope.Thread` gives each benchmark thread its own instance, `Scope.Benchmark` one instance shared by all threads (to measure contention on it), `Scope.Group` one per thread group [Src: JMH 1.37, Scope.java](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/annotations/Scope.java). `@Setup`/`@TearDown` run at `Level.Trial` (default), `Iteration` or `Invocation`; the last wraps every call and is only for calls longer than about a millisecond [Src: JMH 1.37, Level.java](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/annotations/Level.java). Inputs in non-final state fields cannot be constant-folded [Doc: JMHSample_10_ConstantFold](https://github.com/openjdk/jmh/blob/1.37/jmh-samples/src/main/java/org/openjdk/jmh/samples/JMHSample_10_ConstantFold.java); `@Param` repeats the run per listed value.
- **`Blackhole`.** A returned value is consumed by the generated stub; several values go to `Blackhole.consume` [Doc: JMHSample_09_Blackholes](https://github.com/openjdk/jmh/blob/1.37/jmh-samples/src/main/java/org/openjdk/jmh/samples/JMHSample_09_Blackholes.java). On JDK 25, JMH 1.37 uses compiler blackholes, a C2 node that keeps the value alive without a call, and falls back to a non-inlined Java method where the JVM lacks them [Src: JMH 1.37, CompilerHints.java](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/runner/CompilerHints.java). In the lab, the variant that discarded `Math.log(x)` scored more than three times less time per operation than the one that returned it [Lab: JmhRunTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s04/JmhRunTest.java).
- **Score and error.** The score is the mean over all measurement iterations of all forks; the error is the half-width of a 99.9% Student's t confidence interval, and with two samples or fewer it is `NaN` [Src: JMH 1.37, Result.java](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/results/Result.java) [Src: JMH 1.37, AbstractStatistics.java](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/util/AbstractStatistics.java). The lab saw `NaN` with two iterations and a finite error with three [Lab: JmhRunTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s04/JmhRunTest.java).

What JMH does *not* do is make the result relevant: it measures one operation in an isolated, warmed-up JVM, and the README itself only promises "to make avoiding [pitfalls] easier, not avoiding them completely" [Doc: JMH 1.37 README](https://github.com/openjdk/jmh/blob/1.37/README.md). Which questions it can and cannot answer is [Q10.11](#q10-11).

**Follow-ups an interviewer will ask.**
- *Why not one long fork with many iterations?* One fork is one JVM's compiled shape; the error of its iterations says nothing about the next JVM, which may compile differently. Several forks put run-to-run variance into the error [Doc: JMHSample_13_RunToRun](https://github.com/openjdk/jmh/blob/1.37/jmh-samples/src/main/java/org/openjdk/jmh/samples/JMHSample_13_RunToRun.java).
- *How do I benchmark something that must "cost" a fixed amount of CPU, such as a simulated callee?* `Blackhole.consumeCPU(tokens)` burns CPU "almost linear to the number of tokens", with a cost per token that "may vary from system to system" [Src: JMH 1.37, Blackhole.java](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/infra/Blackhole.java). Use it as a relative knob within one run, never as a unit of time.
- *Can JMH measure contention?* Yes, within its model: `-t` or `@Threads` runs several threads against a `Scope.Benchmark` state, and `@Group` runs asymmetric reader/writer groups [Src: JMH 1.37, Scope.java](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/annotations/Scope.java) [Src: JMH 1.37, CommandLineOptions.java](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/runner/options/CommandLineOptions.java). That shows contention on one object, not a service's behavior under load ([Q10.11](#q10-11)).

**Trap to avoid.** Treating a JMH score as a property of the code. It is a property of the code on that JVM, that machine, those inputs and that Blackhole mode, with an error bar; quote all of it or none of it.

</details>

<a id="q10-11"></a>
### Q10.11 · Trade-off · Microbenchmark vs load test vs production profile: which question each one answers

After [Q10.09](#q10-09) and [Q10.10](#q10-10), the team lead asks for a rule: "When do we write a JMH benchmark, when do we run a load test, and when do we just look at production profiles? We cannot afford all three for every change." Argue each side and say when each one wins.

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** They answer different questions, so the choice follows the question. A **production profile** answers "where does this service spend its CPU and allocation now?", is the cheapest once continuous recording is on, and should come first, because it tells you what is worth optimizing. A **microbenchmark** answers "how much does this one operation cost, and which of two implementations is cheaper?", precisely and in isolation, so it is the tool for choosing between implementations of something a profile has already shown to be hot. A **load test** answers "what latency and throughput does the whole service give at this load, and where does it saturate?", and it is the only one that sees queueing, pools, contention and GC under the real allocation rate before production does. The usual order: profile, then benchmark the hot spot, then load-test the change if it touches concurrency or capacity, then confirm in the profile after release.

**Full explanation.** [§4](#4-microbenchmarking-with-jmh-and-why-naive-timing-lies)'s table compares them on warm-up control, protection against the JIT, realism and cost. Here is when each one wins, and how each one misleads when used for the wrong question.

*Production profile wins* when the question is "what is slow?". A continuous JFR recording with the `default` settings is described by the JDK as safe for production at "typically less than 1 %" overhead [Src: JDK 25, default.jfc](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.jfr/share/conf/jfr/default.jfc), and it samples the real traffic, data and type mix at call sites. Its limits: it shows only code that has already shipped, it is statistical, and it says where time goes, not why or what would be faster. Reading one correctly (self time vs the path, allocation sites) is [Q10.15](#q10-15); in the lab, about three quarters of the CPU samples in a small service's hot helper came through one of its two callers (five manual runs; the test asserts that this caller leads by at least half again), the kind of fact no benchmark reveals [Lab: Q10OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/outputs/Q10OutputsTest.java).

*Microbenchmark wins* when the profile has named a hot operation and there are candidate implementations: a key builder, a parser, a serializer, a data structure. It is precise, repeatable and cheap to rerun, and `-prof gc` gives a machine-independent bytes-per-operation figure [Lab: JmhRunTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s04/JmhRunTest.java). It misleads when its conditions differ from production's: a monomorphic call site where production has three implementations ([§2](#2-what-the-jit-does-inlining-devirtualization-intrinsics-and-deoptimization)), a cache-sized input where production's misses the cache, an idle machine where production contends. And it cannot say whether a 2× win on 0.5% of the CPU is worth a line of code; the profile can. The JMH README warns that benchmarks inside a project or an IDE are "less reliable" [Doc: JMH 1.37 README](https://github.com/openjdk/jmh/blob/1.37/README.md), so the benchmark is a small, reviewed piece of code, not a by-product.

*Load test wins* when the change touches what only appears under concurrency: pool sizes, locks, connection limits, timeouts and retries, cache hit ratios, GC behavior at a new allocation rate, or a capacity question before a launch. It is expensive (an environment, realistic data, scripted scenarios, someone who reads the results), and its realism is only that of its scenario: a test that replays one endpoint misses the mix, and one against an empty database misses the query plans production uses. Percentile latency and saturation are [44](44-observability-logging-metrics-slos.md)'s, and cross-tier bottleneck drills are [54](54-architect-production-scenarios.md)'s.

Arguments for skipping each one, and when they hold:
- *"Skip the benchmark; the load test will show it."* True for changes whose effect is large or concurrency-related; false for a 5% CPU saving in one method, which disappears in a load test's noise but adds up across a fleet.
- *"Skip the load test; the benchmark proved it is faster."* Holds for a pure computation that does not change allocation, locking or I/O. Fails as soon as the change adds allocation (GC under load), a lock or a pool.
- *"Skip both; ship and watch the profile."* Holds for low-risk changes behind a feature flag with a quick rollback; fails for capacity questions, where finding out in production means an incident.

**Follow-ups an interviewer will ask.**
- *Can JFR measure the cost of one method in production, like a benchmark?* For a few methods, yes: Java 25's `jdk.MethodTiming` counts calls and their time by instrumenting only the filtered methods; in the lab it counted exactly 1,234 calls of a method called 1,234 times [Lab: MethodTimingTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s06/MethodTimingTest.java). JEP 520 states it is not meant for many methods at once [Doc: JEP 520](https://openjdk.org/jeps/520); it measures real calls, not alternatives, so it complements a benchmark rather than replacing it.
- *Should benchmarks fail the CI build on regression?* On a shared runner, no: scores move with the machine. Keep JMH's JSON results per run on a dedicated machine and review the trend ([§4](#4-microbenchmarking-with-jmh-and-why-naive-timing-lies) Failure modes).
- *What is the first thing to check after a release that was "proven" faster?* The same production profile and the same latency percentiles as before the release, at a comparable load. If the hot frame did not shrink, the benchmark measured something production does not run.

**Trap to avoid.** Answering "always benchmark" or "load test everything". The senior answer starts from the question, and from a profile that says the code matters.

</details>

<a id="q10-12"></a>
### Q10.12 · Concept · `jcmd`, `jstack`, `jmap`, `jstat` and `jinfo`: what each does, the attach mechanism, and which commands stop the application
<!-- ledger: architect-md-04-05 -->

An interviewer asks: "You have a shell in the container of a misbehaving JVM. Walk me through `jcmd`, `jstack`, `jmap`, `jstat` and `jinfo`: what each one is for, how they talk to the JVM, and which of them can make the incident worse because they stop the application." Answer for Java 25.

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** `jcmd` is the general tool: it sends a named diagnostic command to a running JVM (flags, threads, heap summary, class histogram, heap dump, flight recordings, native memory). `jstack` (thread dump), `jmap` (histogram, heap dump) and `jinfo` (flags) are older single-purpose tools for the same commands; `jstat` prints GC and memory counters at an interval. All except `jstat` (and `jps`) use the **attach mechanism**: a local Unix-domain socket that the JVM opens on the first request, for the same OS user only. Cheap commands read state directly (flags, heap summary). Thread dumps, class histograms and heap dumps run as **safepoint operations**, so every application thread stops while they run; histograms and dumps first force a full GC by default, and they take longer as the live heap grows. All of them wait for every thread to reach the safepoint first, so a long time-to-safepoint stalls the command and the application together.

**Full explanation.** Two channels, which fail independently ([§5](#5-the-diagnostic-command-line-tools-jcmd-jstack-jmap-jstat-and-jinfo) explains both):

- **Performance data.** HotSpot publishes counters in an `hsperfdata_<user>` file; `jps` and `jstat` only read that file [Doc: jstat man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jstat.html). In the lab, a JVM started with `-XX:-UsePerfData` was missing from `jps` and `jstat` failed, while `jcmd` still attached [Lab: AttachMechanismTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s05/AttachMechanismTest.java).
- **Attach.** On Linux the tool creates a trigger file and sends `SIGQUIT`; the JVM's `Signal Dispatcher` sees the file and starts the `Attach Listener` thread, which binds `/tmp/.java_pid<pid>` with owner-only permissions and checks each client's user and group [Src: HotSpot jdk-25-ga, attachListener_posix.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/os/posix/attachListener_posix.cpp) [Src: JDK 25, VirtualMachineImpl.java (Linux)](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.attach/linux/classes/sun/tools/attach/VirtualMachineImpl.java). In the lab neither the socket nor the thread existed before the first `jcmd`; after it, both did [Lab: AttachMechanismTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s05/AttachMechanismTest.java). Each tool sends one operation over the socket: `jcmd` sends a command line, `jstack` `threaddump`, `jmap` `inspectheap` or `dumpheap`, `jinfo` `setflag` or `printflag` [Src: HotSpot jdk-25-ga, attachListener.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/services/attachListener.cpp). So the older tools are thin clients of the same machinery, and in Java 25 their man pages mark `jstack`, `jmap`, `jinfo`, `jstat` and `jps` "experimental and unsupported", while `jcmd` has no such note [Doc: jstack man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jstack.html) [Doc: jcmd man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html).

What each one costs the application:

| Question | Command | Older tool | What the target does |
|---|---|---|---|
| Which flags is it running with? | `jcmd <pid> VM.flags` | `jinfo -flags <pid>` | reads the flag table; no pause |
| Arm a heap dump now | `jcmd <pid> VM.set_flag HeapDumpOnOutOfMemoryError true` | `jinfo -flag +HeapDumpOnOutOfMemoryError <pid>` | writes a manageable flag; no pause |
| Heap occupancy | `jcmd <pid> GC.heap_info` | none in 25 | takes the heap lock; no safepoint |
| What are threads doing? | `jcmd <pid> Thread.print -l` | `jstack -l <pid>` | safepoint operations `PrintThreads`, `FindDeadlocks` |
| Which classes fill the heap? | `jcmd <pid> GC.class_histogram` | `jmap -histo:live <pid>` | full GC, then a heap walk, at a safepoint |
| Full heap contents | `jcmd <pid> GC.heap_dump <file>` | `jmap -dump:live,format=b,file=<file> <pid>` | full GC, then every object written, at a safepoint |
| GC trend over time | none | `jstat -gcutil <pid> 1s` | nothing: reads the performance-data file |

Rows: [Src: HotSpot jdk-25-ga, diagnosticCommand.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/services/diagnosticCommand.cpp) [Doc: jcmd man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html) [Doc: jmap man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jmap.html) [Lab: JcmdCommandsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s05/JcmdCommandsTest.java) [Lab: HeapWalkCostTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s05/HeapWalkCostTest.java).

The lab confirmed the pauses from the target's own logs: with `-Xlog:safepoint`, the histogram, the thread dump and the heap dump left safepoint lines named `GC_HeapInspection`, `PrintThreads`, `FindDeadlocks` and `HeapDumper`; with `-Xlog:gc`, a default histogram logged `Pause Full (Heap Inspection Initiated GC)` and a `-all` histogram no collection [Lab: HeapWalkCostTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s05/HeapWalkCostTest.java). Note the inverted defaults: `jcmd GC.class_histogram` collects first unless `-all`, while plain `jmap -histo` sends `-all` and only `-histo:live` collects [Src: JDK 25, JMap.java](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.jcmd/share/classes/sun/tools/jmap/JMap.java).

Every safepoint operation first waits for all Java threads to stop. That waiting time is **time-to-safepoint**, and a thread in a long loop without a safepoint poll makes the dump, and every request thread already stopped, wait with it; `-Xlog:safepoint` prints, per operation, its name and the "Reaching safepoint" and "At safepoint" times ([09 §9](09-jvm-garbage-collection.md#9-safepoints-and-time-to-safepoint), [Q09.27](09-jvm-garbage-collection.md#q09-27)). The Java 8 advice to diagnose this with `-XX:+PrintSafepointStatistics` is out of date: the flag was deprecated in 11, expired in 13, and a Java 25 JVM refuses to start with it [Src: HotSpot jdk-11+28, arguments.cpp](https://github.com/openjdk/jdk/blob/jdk-11+28/src/hotspot/share/runtime/arguments.cpp) [Lab: SafepointLogTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s09/SafepointLogTest.java). JFR records the same safepoints as `jdk.SafepointBegin` events ([§6](#6-profiling-with-jdk-flight-recorder-and-mission-control)).

**Follow-ups an interviewer will ask.**
- *`jcmd` says "Unable to open socket file". Why?* The tool's user differs from the JVM's, it runs in another container that cannot see the target's `/tmp`, or the JVM was started with `-XX:+DisableAttachMechanism` (which fails with `AttachNotSupportedException` instead) [Lab: AttachMechanismTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s05/AttachMechanismTest.java). Run the tool inside the target's container, as its user, from the same JDK; `kill -3 <pid>` still prints a thread dump to the JVM's standard output without attach [Src: HotSpot jdk-25-ga, os.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/os.cpp).
- *And if the JVM is so hung that `jcmd` gets no answer?* `jhsdb jstack --pid <pid>` reads the process from outside through the Serviceability Agent, without the target's cooperation; the man page warns the process may hang or crash when it detaches, so use it on a process you are about to replace [Doc: jhsdb man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jhsdb.html).
- *Do I need JMX enabled to use these tools?* No: attach is local and independent of remote JMX. Inside the process, the same data is available through MXBeans (`ThreadMXBean`, `HotSpotDiagnosticMXBean`), and every `jcmd` command is an operation of the `DiagnosticCommand` MBean [Lab: DiagnosticMXBeanTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s05/DiagnosticMXBeanTest.java).
- *What would you run first, in what order?* The cheap, pause-free ones: `VM.flags`, `GC.heap_info`, `jstat -gcutil` for a minute; then two or three `Thread.print`s a few seconds apart; a histogram or heap dump only when the question is memory, and preferably on an instance taken out of rotation ([§5](#5-the-diagnostic-command-line-tools-jcmd-jstack-jmap-jstat-and-jinfo) Production scenario; the playbook is [§11](#11-a-troubleshooting-playbook-cpu-spikes-slow-leaks-and-peak-hour-oom)).

**Trap to avoid.** Calling a class histogram "read-only, so harmless". It is a forced full GC plus a walk of the whole heap with every application thread stopped; on a large heap at peak, that is an outage you caused.

</details>

<a id="q10-13"></a>
### Q10.13 · Concept · JDK Flight Recorder: events, settings, continuous recording, dumping on demand, and its overhead

An interviewer asks: "What is JDK Flight Recorder, how would you run it in production so the data is there when an incident happens, how do you get the data out, and what does it cost?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** JFR is an event recorder built into HotSpot. The JVM, the JDK libraries and application code write typed events (garbage collections, lock waits, CPU and allocation samples, deoptimizations, custom business events) into thread-local buffers, which go to global buffers and a disk repository of chunk files. Which events are recorded, and with which thresholds and periods, comes from a settings file: `default` ("typically less than 1 %" overhead according to the JDK, meant for continuous use) or `profile` ("around 2 %", for short sessions). In production you start a **continuous recording** at launch, bounded by `maxage` and `maxsize`, and at incident time you **dump** the recent window with `jcmd JFR.dump` while the recording keeps running. Recordings contain sensitive configuration, so treat the files like production data.

**Full explanation.** JFR has been in OpenJDK since Java 11 (JEP 328); before that it was a commercial feature of the Oracle JDK [Doc: JEP 328](https://openjdk.org/jeps/328). Its parts, each detailed in [§6](#6-profiling-with-jdk-flight-recorder-and-mission-control):

- **Events and settings.** Each event type has settings such as `enabled`, `threshold` (record only if it lasted at least this long), `period` (for sampled and periodic events), `stackTrace` and, for some, `throttle` [Doc: Java 25 API, jdk.jfr](https://docs.oracle.com/en/java/javase/25/docs/api/jdk.jfr/jdk/jfr/package-summary.html). `default.jfc` samples Java stacks every 20 ms and records monitor waits of at least 20 ms; `profile.jfc` uses 10 ms for both [Src: JDK 25, default.jfc](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.jfr/share/conf/jfr/default.jfc) [Src: JDK 25, profile.jfc](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.jfr/share/conf/jfr/profile.jfc). Single settings can be overridden on the command line (`jdk.JavaMonitorEnter#threshold=5ms`) [Doc: java man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html).
- **Recording modes.** A *time-fixed* recording has a `duration`; a *continuous* one runs until stopped, and the disk repository drops its oldest chunks once `maxage` or `maxsize` is reached, so "the last 30 minutes" is a setting, not a growing file [Doc: java man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html).
- **Getting data out.** `jcmd <pid> JFR.dump` writes what the recording holds, optionally only the last `maxage` or a `begin`/`end` window, and "the recording continues to run after the data is written" [Doc: jcmd man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html); `dumponexit=true` writes a file when the JVM exits. In the lab, a continuous recording started at launch kept running after `JFR.dump`, and a recording started later with `jcmd JFR.start` on a JVM launched without JFR produced a file that `jfr summary` read [Lab: JfrCommandsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s06/JfrCommandsTest.java). Files are read with `jfr print`, `jfr view`, JDK Mission Control (a separate download) or `RecordingFile` in code; live data with event streaming (`RecordingStream`, since Java 14) [Doc: JEP 349](https://openjdk.org/jeps/349).
- **Overhead.** The producer writes to its own buffer without a lock [Doc: JEP 328](https://openjdk.org/jeps/328); a custom event that no recording enables costs a check and writes nothing, which the lab asserts [Lab: CustomEventTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s06/CustomEventTest.java). The percentages are the JDK's own descriptions of typical cases, not a guarantee: the cost grows with what you enable (shorter sampling periods, zero thresholds, deep stacks: the man page warns that a stack depth above the default 64 "could create significant overhead" [Doc: java man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html)), and Java 25's method timing gives up the usual "less than one percent" target for the methods it instruments [Doc: JEP 520](https://openjdk.org/jeps/520).
- **Sensitive content.** In the lab, a default recording held a `-D…password=…` value, an environment variable and the JVM arguments verbatim [Lab: JfrCommandsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s06/JfrCommandsTest.java); `jfr scrub` removes event types from a copy before it leaves the secure zone [Doc: jfr man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jfr.html).

**Code.** The production pattern as commands (option names from the JDK 25 man pages; the launch line, and a `JFR.dump name=continuous` without the `maxage` window, were run in the lab):

```bash
# At launch: a rolling 30-minute history with the default (production) settings
java -XX:StartFlightRecording=name=continuous,maxage=30m,maxsize=100m -jar orders.jar
# At incident time: the last 15 minutes, written while the recording keeps running
jcmd <pid> JFR.dump name=continuous maxage=15m filename=/diagnostics/incident.jfr
# On a JVM started without JFR: two minutes of the profile settings
jcmd <pid> JFR.start name=profile settings=profile duration=2m filename=/diagnostics/profile.jfr
# First look at a file
jfr summary /diagnostics/incident.jfr
jfr view hot-methods /diagnostics/incident.jfr
```

Sources: [Doc: java man page, `-XX:StartFlightRecording`](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html) [Doc: jcmd man page, JFR.dump and JFR.start](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html) [Doc: jfr man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jfr.html) [Lab: JfrCommandsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s06/JfrCommandsTest.java).

**Follow-ups an interviewer will ask.**
- *Why not start a recording only when the incident happens?* Because the interesting minutes are the ones before you noticed: the lock wait that began the latency spike, the allocation burst before the OOM. A continuous recording has that history; one started afterwards does not ([Q10.19](#q10-19) makes it policy).
- *Where does the repository live, and what happens to it in a container?* In the system's temporary directory unless `repository=` says otherwise [Doc: java man page, `-XX:FlightRecorderOptions`](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html); on an ephemeral container disk it disappears with the pod, so dump to a mounted volume, or stream events out with `RecordingStream`.
- *Does JFR need a licence?* Not on OpenJDK builds since Java 11, where it is part of the JDK [Doc: JEP 328](https://openjdk.org/jeps/328). The licence question was once true for the Oracle JDK 8 commercial feature; check the vendor's terms for an old Java 8 build rather than assuming either way.
- *How do I correlate JFR with a slow business operation?* Define a custom `jdk.jfr.Event` around it (order id, items), with a `@Threshold` so only slow ones are written; it lands in the same file as the GC, lock and deoptimization events of the same seconds [Lab: CustomEventTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s06/CustomEventTest.java).

**Trap to avoid.** Quoting "JFR costs less than 1%" as a fact about your service. It is the JDK's description of the `default` settings in typical cases; enabling more events, shorter periods or deeper stacks costs more, and the way to know is to measure with the recording on and off.

</details>

<a id="q10-14"></a>
### Q10.14 · Difference · Sampling vs instrumenting profilers, safepoint bias, and where JFR and async-profiler fit

An interviewer asks: "What is the difference between a sampling and an instrumenting profiler? What is safepoint bias, and does JFR have it in Java 25? Where does async-profiler fit, and when would you use which?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** A **sampling** profiler looks at what threads are executing at regular intervals and counts stacks: its cost depends on the sampling rate, not on how often your code runs, and its results are statistical. An **instrumenting** profiler adds code to methods and records every call: counts are exact, but the cost grows with every instrumented call, and the added code distorts the timing of the fastest methods most. **Safepoint bias** is a sampling error: a sampler that can only read stacks at safepoints attributes time to the nearest safepoint poll instead of the code that used it. JFR avoided that by reading stacks asynchronously, and since Java 25 (JEP 518) by cooperative sampling that corrects for the bias. async-profiler is a third-party sampling profiler that is also not safepoint-biased and adds native and kernel frames; use JFR first, because it is in every JDK and safe to leave on, and async-profiler when you need what it adds.

**Full explanation.**

| | Sampling | Instrumenting |
|---|---|---|
| Records | a stack every N ms per sampled thread | every entry and exit of the instrumented methods |
| Cost grows with | the sampling rate | the number of instrumented calls |
| Answers | "where does the time go?" (shares) | "how many calls, how long each?" (exact) |
| Blind spot | short or rare methods; bias of the stack-walking method | uninstrumented code; the added code costs time per call and makes methods larger |
| In the JDK | `jdk.ExecutionSample`, `jdk.NativeMethodSample`, `jdk.ObjectAllocationSample` | `jdk.MethodTiming`, `jdk.MethodTrace` (Java 25), for filtered methods only |

Rows: [Doc: JEP 518](https://openjdk.org/jeps/518) [Doc: JEP 520](https://openjdk.org/jeps/520) [Src: JDK 25, default.jfc](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.jfr/share/conf/jfr/default.jfc).

In the lab, both kinds worked as described: execution samples taken every 10 ms named the busy method as the top frame in most samples on its thread [Lab: SamplingProfileTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s06/SamplingProfileTest.java), and method timing filtered to one method counted exactly 1,234 calls for 1,234 calls made [Lab: MethodTimingTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s06/MethodTimingTest.java). JEP 520 frames the trade-off itself: timing "a large number of methods simultaneously" is a non-goal ([§6](#6-profiling-with-jdk-flight-recorder-and-mission-control)).

**Safepoint bias.** HotSpot can walk a thread's stack reliably only at safepoints; "a frequently-executed span of code might not be anywhere near a safepoint", so a profiler that samples only there reports the poll it reached next, often a loop back-edge or method return after the expensive code [Doc: JEP 518](https://openjdk.org/jeps/518) ([09 §9](09-jvm-garbage-collection.md#9-safepoints-and-time-to-safepoint) explains polls). Any sampler built on `Thread.getAllStackTraces()` or `ThreadMXBean` dumps has it, and also stops every thread for each sample: in the lab, each call of `Thread.getAllStackTraces()` left one `Safepoint "ThreadDump"` line in the target's `-Xlog:safepoint` output [Lab: SafepointBiasTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s06/SafepointBiasTest.java). JFR does not sample that way: before Java 25 it suspended a thread anywhere and parsed its stack with heuristics, which the JEP calls inefficient and capable of crashing the JVM when wrong; in Java 25 the sampler records only the program counter and stack pointer, and the thread walks its own stack at its next poll, "adjusting for safepoint bias" [Doc: JEP 518](https://openjdk.org/jeps/518). The JEP keeps one known skew: samples inside an intrinsic are attributed to the last Java frame.

**async-profiler.** By its own description, it "does not suffer from the Safepoint bias problem", uses a "HotSpot-specific API to collect stack traces", and also shows non-Java threads (GC, JIT) and native and kernel frames [Doc: async-profiler README](https://github.com/async-profiler/async-profiler/blob/master/README.md); the JDK's JEPs describe such tools as using "unsupported internal interfaces" [Doc: JEP 518](https://openjdk.org/jeps/518). Java 25's experimental `jdk.CPUTimeSample` (Linux) closes part of the gap: it samples by CPU time rather than wall-clock time and attributes native code to the calling Java method [Experimental in Java 25: jdk.CPUTimeSample event, Linux only, no unlock flag, JEP 509] [Doc: JEP 509](https://openjdk.org/jeps/509).

When each wins: JFR with `default` settings for the always-on recording and the first look at any incident (no agent to install, already in the image); JFR's `profile` settings or method timing for a focused session; async-profiler when the time is in native code, the kernel (system calls, page faults), GC or JIT threads, or when a team already reads its flame graphs; an instrumenting profiler only for a handful of methods whose exact counts matter.

**Follow-ups an interviewer will ask.**
- *My profile shows 30% of CPU in a trivial getter. What is going on?* Either the getter is a safepoint poll site of a biased profiler (the time is in the loop around it), or the call really is frequent and the profile is right. Check with a non-biased sampler (JFR on 25, async-profiler) and look at the frames below it ([Q10.15](#q10-15)).
- *Why do execution samples miss threads that are blocked?* `jdk.ExecutionSample` only samples threads executing Java code; waiting threads appear in `jdk.JavaMonitorEnter`, `jdk.ThreadPark` and thread dumps instead [Src: JDK 25, `jfr metadata`](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jfr.html) ([§7](#7-thread-dumps-states-deadlocks-and-contention)). A CPU profile of a service that is slow because it waits shows little; a wall-clock view is a different question.
- *Is an instrumenting profiler more accurate?* For counts, yes. For time, not necessarily: the inserted code costs time on every call, which matters most for the shortest methods, and it makes the method's bytecode larger, which can push it past C2's inlining size limits and change the compiled code around it ([§2](#2-what-the-jit-does-inlining-devirtualization-intrinsics-and-deoptimization)). JEP 520 instruments only the methods a filter names and makes timing many methods at once a non-goal [Doc: JEP 520](https://openjdk.org/jeps/520).

**Trap to avoid.** "Sampling profilers are inaccurate, instrumenting ones are exact." Sampling is statistically accurate for where time goes once there are enough samples and the sampler is not safepoint-biased; instrumentation is exact for counts and can be the less accurate one for time.

</details>

<a id="q10-15"></a>
### Q10.15 · Concept · Reading a CPU profile and an allocation profile: flame graphs, hot methods vs hot paths, and allocation sites

A catalog service has two request types that share one scoring helper. A JFR recording of it is open in front of you, and the "hot methods" view puts `score` at the top with nearly all of the CPU samples. A colleague proposes to optimize `score`. Explain how to read a CPU profile and an allocation profile before deciding: self time and the path, what a flame graph shows, and where an allocation "happens".

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m10/outputs/Q10_15.java
    static long score(String sku, int rounds) {
        long hash = 7;
        for (int i = 0; i < rounds; i++) {
            hash = hash * 31 + sku.charAt(i % sku.length());
        }
        return hash;
    }

    static long search(String query) {
        lastPage = query.repeat(PAGE_REPEATS); // the result page: about 2.4 KB per search
        return score(query, SEARCH_ROUNDS);
    }

    static long importCatalog(String sku) {
        return score(sku, IMPORT_ROUNDS);
    }

    // One request of each kind per round, so both paths run equally often.
    public static long serve(int rounds) {
        long sink = 0;
        for (int round = 0; round < rounds; round++) {
            sink += search("shoe-" + (round % 10));
            sink += importCatalog("SKU-" + round);
        }
        return sink;
    }
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** A CPU profile is a pile of sampled stacks. Counting only the top frame gives each method's **self** share ("hot methods"), and that top frame is often JDK code your method calls; counting every frame on the stack gives its **total** share, which is what tells you *which caller* makes the hot method hot. In a flame graph, width is the share of samples a frame appears in, height is call depth, and the time is spent where a wide frame has nothing on top of it. Here `score` is the hot method, but about three quarters of its samples come through `importCatalog`, so the better question may be "why does an import score each item with that much work?", not "how do I make `score` faster?". An allocation profile is read the same way, by **weight** (bytes), and its top frame is usually JDK code (`String.repeat`, `Arrays.copyOf`): the site to change is the first application frame below it, and it is often not the CPU leader at all, here `search`.

**Full explanation.** The lab recorded the service for 1.2 s on one named thread with execution samples every 10 ms and allocation samples with stacks, and counted the samples three ways [Lab: Q10OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/outputs/Q10OutputsTest.java). In five manual runs (2026-12-14, 4 CPUs):

| Count | Result (5 runs) | What it answers |
|---|---|---|
| CPU samples on the thread | 116–118 | how much evidence there is |
| … with `score` as the top frame (fresh JVM) | 110–116 | self time: where the CPU executed |
| … with `String.charAt` as the top frame instead, when `charAt` had already run on a non-Latin-1 string in the same JVM | 113 of 117 (one run) | the self-time leader can be JDK code your method calls |
| … with `importCatalog` on the stack | 80–90 | total time of the import path |
| … with `search` on the stack | 27–37 | total time of the search path |
| Allocation samples on the thread | 28–29 | (throttled; read by weight, not count) |
| … weight under `search` | 71%–100% of the bytes | which path allocates |
| … top frame | `String.repeat` (`byte[]`) in all runs; `Unsafe.allocateUninitializedArray` in 2 | where the allocation instruction ran |

The test asserts the invariants behind the table: `score` is the first application frame in more than half of the CPU samples, the import path holds at least half again as many samples as the search path, no allocation sample has a `Q10_15` method as its top frame, and more than half the sampled weight is under `search` [Lab: Q10OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/outputs/Q10OutputsTest.java).

*Hot method vs hot path.* `jfr view hot-methods` ("Java Methods that Execute the Most") ranks top frames [Lab: SamplingProfileTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s06/SamplingProfileTest.java). It is the right first view when one method is simply expensive, and the wrong last view when a cheap method is called too often or with too much work. Its leader is not even stable: in the full lab build, where other tests had already used `String.charAt` on strings that are not Latin-1, not one sample had `score` on top, and a probe reproduced it, with `String.charAt` as the top frame of 113 of 117 samples; the same JIT, given a different history, compiled the same code into a different shape ([§2](#2-what-the-jit-does-inlining-devirtualization-intrinsics-and-deoptimization)). That is why the test, like a careful reader, looks for the first *application* frame rather than the top one. The 3:1 split between the two callers is the 3:1 work they ask of `score` (60,000 rounds against 20,000), and only the frames below the top show it. Optimizing `score` speeds up both paths a little; asking why an import needs 60,000 rounds per item, or whether it can run off the request path, may remove most of the time. A flame graph puts both views in one picture: `score` is a wide plateau at the top, and the two towers under it, `importCatalog` and `search`, have widths in the same 3:1 ratio. The horizontal axis is not time order: the graph "does not preserve information on when a particular stack trace was taken" [Doc: async-profiler, FlameGraph interpretation](https://github.com/async-profiler/async-profiler/blob/master/docs/FlamegraphInterpretation.md) ([§6](#6-profiling-with-jdk-flight-recorder-and-mission-control) Mental model).

*Allocation sites.* `jdk.ObjectAllocationSample` events are throttled samples, each with a `weight`; "aggregating the weights … gives a statistically accurate representation of the allocation pressure", so rank by summed weight, never by the number of events [Src: JDK 25, `jfr metadata`](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jfr.html). The top frame is where the `new` executed, which for strings, collections and builders is inside the JDK; the decision belongs to the first frame of your code below it. In this service the CPU leader (`importCatalog`) and the allocation leader (`search`, through `String.repeat`) are different paths, which is the usual case: CPU and allocation are separate profiles, and a GC problem ([09 §8](09-jvm-garbage-collection.md#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)) is solved from the second, not the first. `jfr view allocation-by-site` and `allocation-by-class` aggregate them [Doc: jfr man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jfr.html).

Three cautions when reading any profile:
- **Stack depth.** JFR records 64 frames by default (the man page: "The maximum is 2048. Values greater than 64 could create significant overhead") [Doc: java man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html); a framework stack deeper than that loses its bottom frames, which are often the request entry point. `jfr print` additionally shows only 5 frames per stack unless `--stack-depth` says otherwise [Doc: jfr man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jfr.html).
- **Inlining does not hide frames.** JFR reports an inlined method as a frame of its own, with the type `Inlined` instead of `JIT compiled` or `Interpreted` [Src: JDK 25, RecordedFrame.java](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.jfr/share/classes/jdk/jfr/consumer/RecordedFrame.java). In three manual runs of the lab's recording, `score` was a `JIT compiled` frame in every sample where it was on top, and in about three quarters of them the caller below it (`search` or `importCatalog`) was an `Inlined` frame inside the compiled `serve`; the path was intact either way. Profiles are of compiled code, but they are read in source terms.
- **What is not sampled.** Execution samples cover threads running Java code; time spent waiting on locks, I/O or a pool is in other events ([Q10.14](#q10-14), [§7](#7-thread-dumps-states-deadlocks-and-contention)).

**Follow-ups an interviewer will ask.**
- *The profile's hottest frame is `HashMap.get`. What do you do?* Look below it: which of your methods calls it, how often, and with which keys. A hot JDK method is almost always a symptom of how it is used (a lookup in a loop, a key with an expensive `hashCode`, [04](04-java-collections-internals.md)), and the fix is in the caller.
- *The allocation profile is dominated by `byte[]` under `String` building. Is the fix a bigger heap?* No: a bigger heap changes how often the collector runs, not how much is allocated. First check whether the strings are needed (logging that formats messages nobody reads is a classic), then size buffers or reuse them; measure the change with JMH `-prof gc` ([§4](#4-microbenchmarking-with-jmh-and-why-naive-timing-lies)) and confirm it in the next profile.
- *How many samples are enough?* Enough that the share you act on is not noise: with 20 ms sampling, one minute of one busy thread gives about 3,000 samples, and a frame at 1% is about 30 of them. Profiles of a few seconds, like the lab's, are enough only for effects as large as these.

**Trap to avoid.** Optimizing the method at the top of the "hot methods" list without reading the frames under it. The top frame says where the CPU was; the path says why it was there, and the fix is usually on the path.

</details>


<a id="q10-16"></a>
### Q10.16 · Concept · Thread states in a dump: RUNNABLE, BLOCKED, WAITING, TIMED_WAITING, and what each lock line means

An interviewer asks: "In a thread dump, what do `RUNNABLE`, `BLOCKED`, `WAITING` and `TIMED_WAITING` tell you, and what do the lines under the frames (`locked`, `waiting to lock`, `waiting on`, `parking to wait for`) add? If I tell you which call a thread is stuck in, can you predict what its entry looks like?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** The state says *why* the thread is not running; the lock line says *what* it waits for. `BLOCKED` means exactly one thing: waiting to enter (or re-enter after `wait`) a `synchronized` monitor that another thread holds, and the line is `- waiting to lock <address>`. `WAITING` and `TIMED_WAITING` mean `Object.wait`, `join`, `sleep` or `LockSupport.park`, with or without a timeout; every `java.util.concurrent` lock, semaphore, queue and future parks, so their threads show `- parking to wait for <address> (a …)`, and the class in that line tells you which kind of synchronizer it is. `RUNNABLE` has no lock line and does not mean "on a CPU": a thread blocked in a socket read is `RUNNABLE`. Only monitors and ownable synchronizers such as `ReentrantLock` have an owner the JVM can name; a semaphore, a queue or a future has none, so the dump cannot point from the waiter to the thread that will release it.

**Full explanation.** The states are the Java API's `Thread.State`, whose Javadoc lists the calls behind each one [Doc: Java 25 API, Thread.State](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Thread.State.html); the lock lines are HotSpot's text, and [§7](#7-thread-dumps-states-deadlocks-and-contention) reads each one with a real entry. The useful skill in an interview, and at 3 a.m., is the reverse mapping: from a call in your code to what its thread will look like. The lab parked one thread in each common blocking call and read its `ThreadInfo`, which names the same object the dump's lock line names [Lab: Q10OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/outputs/Q10OutputsTest.java):

| The thread is in | State | Object it waits on (`ThreadInfo.getLockInfo()`) | Owner known? | Dump line |
|---|---|---|---|---|
| `synchronized (cache)`, held by another thread | `BLOCKED` | the `cache` object's class | yes: the holder | `- waiting to lock` |
| `cache.wait()` | `WAITING` | the `cache` object's class | no (the monitor was released) | `- waiting on` |
| `Thread.sleep(…)` | `TIMED_WAITING` | none | — | none |
| `ReentrantLock.lock()`, held by another thread | `WAITING` | `ReentrantLock$NonfairSync` | yes: the holder | `- parking to wait for` |
| `Semaphore.acquire()` | `WAITING` | `Semaphore$NonfairSync` | no | `- parking to wait for` |
| `ArrayBlockingQueue.take()` on an empty queue | `WAITING` | `AbstractQueuedSynchronizer$ConditionObject` | no | `- parking to wait for` |
| `poll(5, MINUTES)` on the same queue | `TIMED_WAITING` | `AbstractQueuedSynchronizer$ConditionObject` | no | `- parking to wait for` |
| `Future.get()` on a `FutureTask` not yet run | `WAITING` | `FutureTask` | no | `- parking to wait for` |
| `CompletableFuture.join()` on an incomplete future | `WAITING` | `CompletableFuture$Signaller` | no | `- parking to wait for` |
| a socket read with no data | `RUNNABLE` | none | — | none |

The last row is from §7's lab [Lab: ThreadStatesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s07/ThreadStatesTest.java); the others are one test. Three things in the table are easy to get wrong:

- **The parked-on object is often an internal helper, not the object you called.** `ReentrantLock` parks on its `Sync`, `ArrayBlockingQueue.take` waits on the queue lock's `notEmpty` condition [Src: JDK 25, ArrayBlockingQueue.java](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ArrayBlockingQueue.java), `FutureTask.get` parks on the task itself [Src: JDK 25, FutureTask.java](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/FutureTask.java), and `CompletableFuture.join` creates a `Signaller` node and parks on it [Src: JDK 25, CompletableFuture.java](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java). The class name tells you the *kind* of wait; the frames below it tell you *which* lock, queue or future, and the code that called it.
- **"Owner known" decides how far a dump can take you.** For a monitor, the holder's frame shows `- locked <same address>`; for a `ReentrantLock`, the holder lists the address under `Locked ownable synchronizers:`, which only `Thread.print -l` prints [Lab: ThreadDumpTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s07/ThreadDumpTest.java). A semaphore permit, a queue element or a future's result belongs to nobody, so a pile of threads parked on one of those has no arrow to the culprit; that is the pool-starvation case of [Q10.18](#q10-18).
- **`WAITING` after `wait()` is not holding the lock.** `wait()` releases the monitor, and a notified thread that cannot get it back becomes `BLOCKED` with `- waiting to re-lock in wait()` ([§7](#7-thread-dumps-states-deadlocks-and-contention) shows the lab's entry).

**Follow-ups an interviewer will ask.**
- *Two hundred threads are `WAITING (parking)` on the same address. Lock contention or something else?* Read the class in the lock line. `ReentrantLock$NonfairSync` is contention on a lock: find the owner with `-l` and read its stack. `Semaphore$NonfairSync`, a `ConditionObject` or a `FutureTask` is a wait for a permit, an element or a result that nobody owns: look for the threads that should be releasing it, usually `RUNNABLE` in a slow call ([Q10.18](#q10-18)).
- *How do you tell a `RUNNABLE` thread that computes from one that waits on the network?* By the top frame (`SocketInputStream.read` and other I/O frames are waits) and by `cpu=` in the header across two or three dumps: a waiting thread's CPU time stays flat ([§7](#7-thread-dumps-states-deadlocks-and-contention)).
- *Do virtual threads have these states?* Yes, `Thread.State` is the same API, but `Thread.print` lists only platform threads; a virtual thread appears in `jcmd Thread.dump_to_file -format=json` [Lab: ThreadStatesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s07/ThreadStatesTest.java). Reading those dumps at scale is [14](14-concurrency-virtual-threads.md)'s.

**Trap to avoid.** Measuring lock contention by counting `BLOCKED` threads. Only `synchronized` produces `BLOCKED`; a service built on `ReentrantLock`, pools and futures can have every thread stuck and not one of them `BLOCKED`.

</details>

<a id="q10-17"></a>
### Q10.17 · Output · Read this thread dump: which threads are deadlocked, on which locks, and which thread would you look at first?
<!-- ledger: data-storage-md-01-07, honeywell-optum-md-01-26 -->

An inventory service stops answering. You take `jcmd <pid> Thread.print -l` and find these six application threads (headers shortened to name, ids and state; JDK frames between `Unsafe.park` and `ReentrantLock.lock` and the lambda and `Thread.run` frames at the bottom are cut, marked `…`). The dump ends with a deadlock section. What does that section print, which threads does it name and on which locks, and which thread would you investigate first?

```text
"order-worker-1" #23 [5893] daemon … nid=5893 waiting on condition
   java.lang.Thread.State: WAITING (parking)
	at jdk.internal.misc.Unsafe.park(java.base@25.0.5.1/Native Method)
	- parking to wait for  <0x000000073781f620> (a java.util.concurrent.locks.ReentrantLock$NonfairSync)
	…
	at dev.interview.jvm.m10.outputs.Q10_17.reserve(Q10_17.java:35)
	- locked <0x000000073781e6c8> (a dev.interview.jvm.m10.outputs.Q10_17$Stock)
	…
   Locked ownable synchronizers:
	- None

"ledger-flusher" #24 [5894] daemon … nid=5894 waiting for monitor entry
   java.lang.Thread.State: BLOCKED (on object monitor)
	at dev.interview.jvm.m10.outputs.Q10_17.flush(Q10_17.java:50)
	- waiting to lock <0x000000073781e6c8> (a dev.interview.jvm.m10.outputs.Q10_17$Stock)
	…
   Locked ownable synchronizers:
	- <0x000000073781f620> (a java.util.concurrent.locks.ReentrantLock$NonfairSync)

"http-nio-8080-exec-1" #25 [5895] daemon … nid=5895 waiting for monitor entry
   java.lang.Thread.State: BLOCKED (on object monitor)
	at dev.interview.jvm.m10.outputs.Q10_17.checkStock(Q10_17.java:60)
	- waiting to lock <0x000000073781e6c8> (a dev.interview.jvm.m10.outputs.Q10_17$Stock)
	…
(http-nio-8080-exec-2 and http-nio-8080-exec-3: the same three lines)

"report-job" #28 [5898] daemon … nid=5898 waiting on condition
   java.lang.Thread.State: WAITING (parking)
	at jdk.internal.misc.Unsafe.park(java.base@25.0.5.1/Native Method)
	- parking to wait for  <0x000000073781f620> (a java.util.concurrent.locks.ReentrantLock$NonfairSync)
	…
	at dev.interview.jvm.m10.outputs.Q10_17.monthlyReport(Q10_17.java:66)
	…
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** The section names exactly two threads, `order-worker-1` and `ledger-flusher`, in one cycle that mixes a `ReentrantLock` and a monitor (addresses differ from run to run):

```text
Found one Java-level deadlock:
=============================
"order-worker-1":
  waiting for ownable synchronizer 0x000000073781f620, (a java.util.concurrent.locks.ReentrantLock$NonfairSync),
  which is held by "ledger-flusher"

"ledger-flusher":
  waiting to lock monitor 0x00007fb574000f30 (object 0x000000073781e6c8, a dev.interview.jvm.m10.outputs.Q10_17$Stock),
  which is held by "order-worker-1"
```

followed by the two threads' stacks and `Found 1 deadlock.`. The three request threads and `report-job` are not in it: they wait for locks that cycle members hold, but nothing waits for *them*, so they are victims, not part of the cycle. Look first at the two cycle threads, at `reserve` and `flush`: one takes the stock monitor and then the ledger lock, the other the reverse, and that inconsistent order is the bug. The pile of `BLOCKED` request threads is where users feel it, not where it starts.

**Full explanation.** The cycle can be read from the entries alone, which is how to check the JVM's report and how to find a cycle it cannot report. Follow each waiting thread to the owner of what it waits for:

1. `order-worker-1` is parked on `…f620`, a `ReentrantLock$NonfairSync`. Who owns it? Not visible in its own entry; it is in `ledger-flusher`'s `Locked ownable synchronizers:` list, which exists only because the dump was taken with `-l` [Lab: ThreadDumpTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s07/ThreadDumpTest.java).
2. `ledger-flusher` is `BLOCKED` on `…e6c8`, a `Q10_17$Stock` monitor, and `order-worker-1`'s `reserve` frame shows `- locked <0x000000073781e6c8>`.
3. The arrows close: worker → ledger lock → flusher → stock monitor → worker. That is a deadlock: each holds what the other needs, and neither can make progress.
4. The other four threads point *into* the cycle (`http-nio-*` at the stock monitor the worker holds, `report-job` at the ledger lock the flusher owns), and no arrow leaves them back into it. They will wait as long as the cycle lasts, which is forever.

HotSpot's detector does the same walk over the "waits for a lock owned by" relation at the safepoint of the dump, following monitor owners and, for parked threads, the exclusive owner of an `AbstractOwnableSynchronizer`, which is why a cycle that mixes a `synchronized` block and a `ReentrantLock` is reported as one [Src: HotSpot jdk-25-ga, threadService.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/services/threadService.cpp). The test runs this service in a child JVM, takes `jcmd Thread.print -l`, and asserts the invariants: `Found 1 deadlock.`; the report names only `order-worker-1` and `ledger-flusher`, with the two wait lines above; the three request threads are `BLOCKED` on the address `order-worker-1` shows as locked; and `report-job` parks on the address listed under `ledger-flusher`'s ownable synchronizers [Lab: Q10OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/outputs/Q10OutputsTest.java). It never asserts an address, which changes with every run.

There is no recovery inside the process. A thread blocked entering a monitor does not react to `interrupt()`, whose Javadoc lists only `wait`, `join`, `sleep`, interruptible channels and selectors [Doc: Java 25 API, Thread.interrupt](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Thread.html#interrupt()), and `ReentrantLock.lock()` "lies dormant until the lock has been acquired" [Doc: Java 25 API, ReentrantLock.lock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantLock.html#lock()). So the incident ends with a restart, after the dump is saved; the fix ends it for good.

**Code.** The two paths that take the same two locks in opposite orders, and the two that queue behind them:

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m10/outputs/Q10_17.java
    // Order path: stock first, then the ledger.
    static void reserve() {
        synchronized (STOCK) {
            STOCK.available--;
            arriveAndAwait();
            LEDGER.lock.lock();
            try {
                LEDGER.entries++;
            } finally {
                LEDGER.lock.unlock();
            }
        }
    }

    // Flush path: the ledger first, then stock.
    static void flush() {
        LEDGER.lock.lock();
        try {
            arriveAndAwait();
            synchronized (STOCK) {
                LEDGER.entries = STOCK.available;
            }
        } finally {
            LEDGER.lock.unlock();
        }
    }

    // Request path: only reads the stock.
    static int checkStock() {
        synchronized (STOCK) {
            return STOCK.available;
        }
    }
```

`arriveAndAwait()` is the lab's latch: it makes each thread hold its first lock before it asks for the second, so the deadlock forms on every run instead of once a week under load. The fix is one global order (both paths take `STOCK` before the ledger lock), or `tryLock` with a timeout on the second lock so a thread can back off; why cycles form and how ordering prevents them is [12 § 4](12-concurrency-locks-atomics-collections.md#4-deadlock-livelock-and-starvation-conditions-lock-ordering-and-detection)'s topic.

**Follow-ups an interviewer will ask.**
- *The dump has no deadlock section, but every request thread is stuck. Is it still a deadlock?* Possibly one the detector cannot see: waits on semaphores, queues and futures have no owner, read locks are not ownable synchronizers, class-initialization waits show `RUNNABLE`, and a cycle through the database shows Java threads `RUNNABLE` in socket reads ([§7](#7-thread-dumps-states-deadlocks-and-contention)). Or it is not a cycle at all but starvation ([Q10.18](#q10-18)).
- *What changes without `-l`?* The deadlock report still names both threads and both locks [Lab: ThreadDumpTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s07/ThreadDumpTest.java), but `ledger-flusher`'s entry no longer says it owns the `ReentrantLock`, so `report-job` would look like it waits for a lock nobody holds.
- *How would the service find this itself?* `ThreadMXBean.findDeadlockedThreads()` runs the same search in-process and covers ownable synchronizers, unlike `findMonitorDeadlockedThreads()`; [§7](#7-thread-dumps-states-deadlocks-and-contention) shows a watchdog built on it [Lab: DeadlockDetectorTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s07/DeadlockDetectorTest.java).

**Trap to avoid.** Starting from the largest group of stuck threads. Three `BLOCKED` request threads on the stock monitor look like "contention on `Stock`", and the natural fix (a faster `checkStock`, a bigger pool) changes nothing; the deadlock report at the end of the dump names the two threads that matter.

</details>

<a id="q10-18"></a>
### Q10.18 · Production scenario · Every request thread is busy, CPU is idle and latency explodes: three thread dumps show pool starvation

A quote API runs on 2 vCPUs with a fixed pool of 50 request workers. During a sales event, p99 latency goes from 150 ms to the 30 s client timeout, then almost every request times out. CPU is at 4%, the heap and GC log look normal, no errors are logged, and the health endpoint (served by another thread pool) is green. You take three thread dumps five seconds apart. Walk through the diagnosis.

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Busy threads with idle CPU means the threads are *waiting*, so the question is what for. Three dumps answer it: in all three, all 50 `quote-worker-*` threads sit in the same frame, `WAITING (parking)` on a `FutureTask` inside `QuoteService.quote`, there is no deadlock section, and their `cpu=` does not move. Each worker is a request that fanned out its parts into the *same* pool and blocked on them; the parts sit in the pool's queue behind those very requests, so nothing can run them. That is pool starvation, a self-inflicted wait without a cycle the JVM can see. The fix is a separate pool for the parts, or composing the parts without blocking a worker; prevention is pool metrics (active threads, queue length, wait time) and timeouts on every wait.

**Full explanation.**

*What the symptoms say.* Low CPU rules out the hot-loop and collector branches of the playbook ([§11](#11-a-troubleshooting-playbook-cpu-spikes-slow-leaks-and-peak-hour-oom)): both burn CPU. A normal GC log rules out pauses. A green health check served by another pool says the JVM is alive and the problem is inside one pool. Everything points at threads that wait.

*Hypotheses, most likely first for this profile:*

1. **A downstream resource pool is exhausted** (database connections, an HTTP client's connection pool). Request threads park waiting for a connection; the few threads that have one are `RUNNABLE` in a socket read to a slow dependency.
2. **The pool starves itself**: tasks that submit sub-tasks to their own bounded pool and block on them.
3. **Lock contention**: many threads `BLOCKED` (or parked on a `ReentrantLock`) behind one owner that does slow work while holding the lock.
4. **A deadlock**: a cycle among a few threads, with the rest queued behind it ([Q10.17](#q10-17)).

*The evidence that separates them, all from the three dumps* ([§7](#7-thread-dumps-states-deadlocks-and-contention) shows the counting commands):

| Hypothesis | What the dumps show | Owner visible? |
|---|---|---|
| 1. Downstream pool exhausted | many workers parked in the pool's acquire (a `Semaphore`, a `ConditionObject`), a few `RUNNABLE` in `SocketInputStream.read` with flat `cpu=` | no: a permit has no owner; you find the holders by their frames |
| 2. Self-starvation | every worker of one pool parked on a `FutureTask` in the same frame of the same method; the pool's own tasks are the ones awaited | no |
| 3. Lock contention | many threads waiting on one address; one owner, whose stack moves between dumps | yes: `- locked` or, with `-l`, `Locked ownable synchronizers` |
| 4. Deadlock | `Found one Java-level deadlock` at the end | yes |

The lab built hypotheses 1 and 2. For 1, five threads waiting for a one-permit `Semaphore` were `WAITING (parking)` on one `Semaphore$NonfairSync`, and the thread holding the permit was `RUNNABLE` in a socket read with nothing in the dump tying it to them [Lab: ThreadStatesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s07/ThreadStatesTest.java). For 2, a two-worker pool shared by requests and their parts, hit by a burst of two requests, parked both workers on a `FutureTask` with four parts in the queue, two active threads, no deadlock reported by `findDeadlockedThreads()`, and neither request done [Lab: Q10OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/outputs/Q10OutputsTest.java). In this incident the frames name `QuoteService.quote` in all 50 workers and the parked-on class is `FutureTask`, which is hypothesis 2: a burst of 50 concurrent quotes is enough to fill every worker with a request waiting for parts that only those same workers could run.

**Code.** The service as written: one pool injected twice in production wiring, `new QuoteService(pool, pool)`.

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m10/outputs/Q10_18.java
        public Future<Long> handle(List<String> skus) {
            return requests.submit(() -> quote(skus));
        }

        private long quote(List<String> skus) throws InterruptedException, ExecutionException {
            List<Future<Long>> priced = new ArrayList<>();
            for (String sku : skus) {
                priced.add(parts.submit(() -> price(sku)));
            }
            long total = 0;
            for (Future<Long> part : priced) {
                total += part.get(); // a request worker waits here for a part
            }
            return total;
        }
```

Below a burst as large as the pool the code works, because some worker is free to run the parts; at the burst it stops completely and never recovers on its own, because no part can ever start. That cliff is why it passes every functional test.

*Fix.* Give the parts their own pool, so a request worker never waits for work queued behind itself; with `new QuoteService(requestPool, partsPool)` the same burst completed with the right totals [Lab: Q10OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/outputs/Q10OutputsTest.java). Alternatives: compose the parts asynchronously (`CompletableFuture.allOf` and a callback, so no thread blocks) or run small parts inline. Bound the waits too: `part.get(2, SECONDS)` turns a silent standstill into failed requests and a log line. During the incident itself, the stuck requests never finish, so the instance must be restarted after the dumps are saved. Pool sizing, bulkheads and executor design are [13 § 12](13-concurrency-executors-and-completablefuture.md#12-pool-exhaustion-thread-starvation-deadlock-and-slow-downstreams-diagnosis-and-design-rules)'s and [42](42-resilience-patterns.md)'s topics.

*Prevention and what to monitor.* Name every pool's threads, so the dump says *which* pool starved ([§7](#7-thread-dumps-states-deadlocks-and-contention)). Export each pool's active count, queue length and task wait time (`ThreadPoolExecutor` exposes `getActiveCount()` and `getQueue()`; the lab read both) and alert when active equals the maximum while the queue grows; dashboards and alert design are [44](44-observability-logging-metrics-slos.md)'s. Put a timeout on every blocking wait and every downstream call. And load-test with bursts at and above the pool size, not only at the average rate.

**Follow-ups an interviewer will ask.**
- *Why did the health check stay green?* It ran on another pool and checked only that the process answers. A readiness check that exercises the request pool (or reports its queue length) would have taken the instance out of rotation; probe design is [49](49-containers-kubernetes-and-aws.md)'s.
- *Would virtual threads fix it?* They remove the fixed number of request threads, so a burst no longer fills a pool of workers; but if the parts still go to a bounded pool, or a semaphore bounds the database calls, the same wait moves there. Virtual threads also leave `Thread.print`, so the evidence is in `Thread.dump_to_file -format=json` ([§7](#7-thread-dumps-states-deadlocks-and-contention), [14](14-concurrency-virtual-threads.md)).
- *What if the dumps showed hypothesis 1 instead?* Then the starved pool is the connection pool, and the cause is downstream: the holders' frames name the slow call. Fix the dependency or its timeout first; a bigger connection pool only moves the queue into the database.

**Trap to avoid.** Raising the pool size. With self-starvation it only raises the size of the burst that freezes the service (the lab's pool of two froze on two concurrent requests; a pool of 200 freezes on 200), and with an exhausted downstream it adds load to the dependency that is already slow.

</details>

<a id="q10-19"></a>
### Q10.19 · Design · A diagnostics policy for production: which flags, recordings and logs are on before the incident, and where artifacts go
<!-- ledger: architect-md-04-13 -->

An interviewer asks: "You are setting the JVM launch options for a fleet of Java 25 services in containers. Design the diagnostics policy: what is switched on before any incident, what each setting costs, where the artifacts go, and why enable `-XX:+HeapDumpOnOutOfMemoryError` at all?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Turn on, at launch, everything that is cheap while nothing is wrong and impossible to get afterwards: a rotating GC and safepoint log; a continuous JFR recording bounded by age and size; a heap dump on the first `OutOfMemoryError`; a fixed path for the fatal-error log; and, where native memory matters, Native Memory Tracking at `summary`. Then decide what an `OutOfMemoryError` does: exit, so the orchestrator replaces a half-alive process. Every artifact goes to a mounted volume with the process id in its name, because the container's own disk disappears with it, and every artifact is treated as production data. The heap dump on OOM is enabled because the moment of the error is the only moment the leak's evidence is guaranteed to be in memory, the process is dying anyway, and after the restart it is gone. One interaction must be designed for: `-XX:+ExitOnOutOfMemoryError` loses the flight recording of the minutes before the error.

**Full explanation.** The policy, with what each line costs and where its file goes:

| Evidence | Setting | Cost while healthy | Where it goes |
|---|---|---|---|
| GC pauses, causes, safepoints | `-Xlog:gc*,safepoint:file=…/gc-%p.log:time,uptime,level,tags:filecount=10,filesize=20m` | one log line per event | volume, rotated; `filecount=0` would let a restart overwrite the crash's log [Lab: GcLogFormatTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s08/GcLogFormatTest.java) |
| The last 30 minutes of everything | `-XX:StartFlightRecording=name=continuous,maxage=30m,maxsize=200m` with `-XX:FlightRecorderOptions:repository=…,dumppath=…` | the `default` settings, documented as "typically less than 1 %" ([Q10.13](#q10-13)) | the repository on the volume; `jcmd JFR.dump` on demand; after a crash, an emergency recording in `dumppath` (default: the working directory) [Doc: jcmd man page, JFR.configure](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html) |
| The heap at the first OOM | `-XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=<dir> -XX:HeapDumpGzipLevel=1` | none until the error | `java_pid<pid>.hprof.gz` in the directory ([§8](#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)) |
| What happens after the OOM | `-XX:+ExitOnOutOfMemoryError` (exit 3) or `-XX:+CrashOnOutOfMemoryError` (fatal-error log, core dump if enabled) | none | — ([§9](#9-outofmemoryerror-kinds-and-what-each-one-means)) |
| A JVM crash | `-XX:ErrorFile=…/hs_err_pid%p.log` | none | volume; the default is the working directory [Doc: java man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html) |
| Native memory by JVM area | `-XX:NativeMemoryTracking=summary` | a small tracking overhead, reported as its own category ([§10](#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)) | `jcmd VM.native_memory` on demand; it cannot be switched on later [Lab: NativeMemoryTrackingTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/NativeMemoryTrackingTest.java) |
| Threads, histograms, heap dumps on demand | nothing: the attach mechanism is on by default | none until used | taken by the operator ([§5](#5-the-diagnostic-command-line-tools-jcmd-jstack-jmap-jstat-and-jinfo)) |

`%p` expands to the process id in `-Xlog` file names, `ErrorFile`, `HeapDumpPath` and the JFR `filename` [Doc: java man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html), so restarted processes never overwrite each other's evidence; a heap dump refuses to overwrite an existing file at all ([§8](#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)).

*Why the heap dump on OOM.* A leak's evidence is the object graph at its fullest, and the only moment it is guaranteed to be in memory is the error itself. At that moment the dump costs nothing extra (the process is about to die or be replaced), it is written before any `OnOutOfMemoryError` command runs and only once per process [Src: HotSpot jdk-25-ga, debug.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/utilities/debug.cpp), and without it the next step is waiting days for the leak to grow again on a live instance. Its limit: it fires for heap, Metaspace, compressed class space and array-size errors, not for direct-buffer or native-thread errors ([§9](#9-outofmemoryerror-kinds-and-what-each-one-means)). Both flags are manageable, so a fleet that forgot them can be armed with `jcmd VM.set_flag`, but the launch command is where they belong [Lab: JcmdCommandsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s05/JcmdCommandsTest.java).

*The interaction to design for: the OOM flag decides whether the recording survives.* JFR writes the `dumponexit` file from a shutdown hook, a Java thread that allocates [Src: JDK 25, ShutdownHook.java](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.jfr/share/classes/jdk/jfr/internal/ShutdownHook.java), and `ExitOnOutOfMemoryError` leaves through `os::_exit(3)`, "quick exit with no cleanup hooks run" [Src: HotSpot jdk-25-ga, debug.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/utilities/debug.cpp). A crash takes another path: the JVM's error handler writes an *emergency* recording named `hs_err_pid<pid>.jfr` into the `dumppath` directory, or the working directory when none is set [Src: HotSpot jdk-25-ga, jfrEmergencyDump.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/jfr/recorder/repository/jfrEmergencyDump.cpp), and the `hs_err` log names its location. The lab found that out the hard way: before it set `dumppath`, every crash run left an `hs_err_pid<pid>.jfr` in the lab's working directory. The lab ran the policy above in a 32 MB child that filled its heap, three ways [Lab: Q10OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/outputs/Q10OutputsTest.java):

| OOM flag | Exit code | Heap dump, GC log | `dumponexit` file | Repository chunk |
|---|---|---|---|---|
| `-XX:+ExitOnOutOfMemoryError` | 3 | written | created, 0 bytes | present, unreadable (`RecordingFile` throws `IOException`; `jfr summary` reported the file "stuck in locked stream state") |
| `-XX:+CrashOnOutOfMemoryError` (core dumps off) | non-zero (1 in the lab), plus `hs_err_pid<pid>.log` | written | 0 bytes, but an emergency recording `hs_err_pid<pid>.jfr` is written to `dumppath` | readable; both files hold the GC events up to the crash |
| neither | 1 (the error ended `main`) | written | written by the hook if it can run in the full heap: under Serial in every run, under G1 empty in nine manual runs and written in one test run (2026-12-15) | — |

So the choice is a trade-off, not a default. `ExitOnOutOfMemoryError` gives the fastest clean restart and a heap dump, and no JFR history of the minutes before the error; `CrashOnOutOfMemoryError` keeps that history in the emergency recording and the repository chunk and adds a fatal-error log, at the cost of a crash report on every OOM, and a core dump unless `-XX:-CreateCoredumpOnCrash` turns it off; neither flag leaves a half-alive process ([§9](#9-outofmemoryerror-kinds-and-what-each-one-means) Production scenario). A sound policy picks one of the first two and keeps the GC log and the heap dump for the OOM case, which are written either way.

*Where artifacts go and who can read them.* A mounted volume sized for the largest heap dump (about the size of the heap, [§8](#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)), copied off before the next incident fills it; volume mechanics are [49](49-containers-kubernetes-and-aws.md)'s. Heap dumps hold every string in the heap, recordings hold the JVM's arguments and environment [Lab: JfrCommandsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s06/JfrCommandsTest.java), and thread dumps map the code: access-controlled storage, a retention period, and never a ticket attachment ([§8](#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size), [§11](#11-a-troubleshooting-playbook-cpu-spikes-slow-leaks-and-peak-hour-oom)).

**Code.** The policy as a launch command. The lab runs these options with its own paths, adding the OOM flag under test [Lab: Q10OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/outputs/Q10OutputsTest.java); NMT, whose cost is §10's, is not in that run.

```bash
java -XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=/diagnostics/dumps -XX:HeapDumpGzipLevel=1 \
     -XX:+ExitOnOutOfMemoryError \
     -XX:ErrorFile=/diagnostics/logs/hs_err_pid%p.log \
     -Xlog:gc*,safepoint:file=/diagnostics/logs/gc-%p.log:time,uptime,level,tags:filecount=10,filesize=20m \
     -XX:FlightRecorderOptions:repository=/diagnostics/jfr/repository,dumppath=/diagnostics/jfr \
     -XX:StartFlightRecording=name=continuous,maxage=30m,maxsize=200m,dumponexit=true,filename=/diagnostics/jfr/exit-%p.jfr \
     -XX:NativeMemoryTracking=summary \
     -jar quote-service.jar
```

**Follow-ups an interviewer will ask.**
- *What can still be added to a running JVM, and what cannot?* The heap-dump flags (manageable, `VM.set_flag`), a recording (`JFR.start`) and a log configuration (`VM.log`, [09 §8](09-jvm-garbage-collection.md#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)) can be added live; NMT cannot ([§10](#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)), and a recording started now has no history. That is the argument for the launch command.
- *How do you know the policy works?* Force an `OutOfMemoryError` in a staging instance once per platform change and check that the dump, the logs and the recording (or its absence, with `ExitOnOutOfMemoryError`) appear on the volume with the right names and permissions; a wrong `HeapDumpPath` fails silently, with one `Unable to create` line ([§8](#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)).
- *If the JFR history before an OOM matters and you keep `ExitOnOutOfMemoryError`?* Dump the continuous recording on a schedule (`jcmd JFR.dump maxage=…`) or stream it out with `RecordingStream` ([Q10.13](#q10-13)); what was written before the exit is then outside the process.

**Trap to avoid.** Turning on `dumponexit=true` and assuming the recording of an OOM will be there. With `ExitOnOutOfMemoryError` the hook never runs and the file is empty; without it, the hook has to allocate in the heap that just ran out.

</details>

<a id="q10-20"></a>
### Q10.20 · Concept · Shallow vs retained size, the dominator tree and paths to GC roots: how a heap analyser finds a leak
<!-- ledger: architect-md-04-11, honeywell-optum-md-01-36 -->

An interviewer asks: "You have two heap dumps of a leaking service, taken hours apart, open in Eclipse MAT. Explain shallow size, retained size, the dominator tree and the path to GC roots, and how you use them, and the comparison of the two dumps, to name the leak."

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** *Shallow size* is the memory of one object by itself. *Retained size* is what would be freed if that object were collected: the object plus everything reachable only through it. Object X *dominates* Y when every path from the GC roots to Y goes through X; arranging objects under their nearest dominator gives the *dominator tree*, and an object's retained size is the sum of its subtree, so one tree gives every retained size at once. A leak suspect is an object near the top of that tree that retains a large share of the heap, usually a collection where many small objects accumulate; its *path to GC roots*, ignoring weak and soft references, names the field that keeps it alive. Two dumps cannot be compared object by object, because object ids are addresses that change; compare aggregates (class counts, retained sizes of the suspects), find what grew, and chase the owner of what grew.

**Full explanation.** The definitions are the ones Eclipse MAT documents, and they are tool-neutral: any heap analyser computes the same things from the same HPROF file [Doc: Eclipse MAT, Shallow vs. Retained Heap](https://github.com/eclipse-mat/mat/blob/master/plugins/org.eclipse.mat.ui.help/concepts/shallowretainedheap.html) [Doc: Eclipse MAT, Dominator Tree](https://github.com/eclipse-mat/mat/blob/master/plugins/org.eclipse.mat.ui.help/concepts/dominatortree.html). [§8](#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size) draws a session cache and its dominator tree, computed by the lab's model; the answer needs only three facts from it:

- **Shallow size ranks the wrong objects first.** In that model the two `byte[]` payloads are the largest objects, and each is kept alive by a 24-byte `Session`. A histogram (shallow bytes by class) therefore puts `byte[]` at the top of almost every Java heap; in the lab's real leak, `[B`, `HashMap$Node` and the boxed keys outranked the leaking class [Lab: HistogramGrowthTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/HistogramGrowthTest.java).
- **Retained size is "would be freed", not "is reachable from".** The registry reaches both sessions but retains only one, because a request thread also reaches the second: removing the registry would not free it. Shared objects are retained by their nearest common dominator, which can be the analyser's virtual root above all GC roots [Lab: DominatorTreeTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/DominatorTreeTest.java).
- **Only strong references keep objects alive.** An object reached only through a weak or soft reference retains nothing in the model, and a path to GC roots that runs through one is a false lead; MAT's query excludes such paths when asked [Doc: Eclipse MAT, Path to GC Roots](https://github.com/eclipse-mat/mat/blob/master/plugins/org.eclipse.mat.ui.help/reference/inspections/path_to_gc_roots.html).

*The method, in order.* (1) Open the dominator tree, sorted by retained size: the top entries are the candidates, and MAT's Leak Suspects report flags any that retains at least 10% of the heap by default. (2) Inside a candidate, find the *accumulation point*, "an object with a big difference between the retained size of itself and the largest retained size of a child object": a map's table or a list's array, under which thousands of small entries each retain little [Doc: Eclipse MAT, Running Leak Suspect Report](https://github.com/eclipse-mat/mat/blob/master/plugins/org.eclipse.mat.ui.help/tasks/runningleaksuspectreport.html). (3) Ask for its path to GC roots, excluding weak and soft references: the chain ends at a static field, a thread, or a JNI reference, and the field just above the accumulation point is the one the code must stop filling. (4) Inspect a few entries to learn *what* accumulates (keys, timestamps, the request that added them).

*Comparing two dumps.* Object ids in a dump "are just the addresses at which the objects are located", and collectors move objects, so MAT compares aggregates, such as histograms and the retained sets of chosen objects, rather than individual objects [Doc: Eclipse MAT, Comparing Objects](https://github.com/eclipse-mat/mat/blob/master/plugins/org.eclipse.mat.ui.help/tasks/comparingdata.html). The question the comparison answers is "what grows?": the application class whose instance count rose between the dumps, in step with traffic, and the retained size of its owner. Two class histograms answer the first half far more cheaply than two dumps (in the lab, the leaking class grew by exactly the 20,000 entries added between them [Lab: HistogramGrowthTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/HistogramGrowthTest.java)), so in practice one histogram diff picks the class and one dump finds its owner ([Q10.22](#q10-22) is that hunt).

**Follow-ups an interviewer will ask.**
- *Why does the analyser add a root that is not a real object?* The dominator relation is defined from a single start node, and a heap has many GC roots (static fields of loaded classes, thread stacks, JNI references, [09 §1](09-jvm-garbage-collection.md#1-reachability-gc-roots-and-what-a-collector-guarantees)); a virtual root pointing at all of them makes one tree, and objects reachable from two different roots hang directly under it [Lab: DominatorTreeTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/DominatorTreeTest.java).
- *My dump is 20 GB and MAT runs out of memory on my laptop. Now what?* MAT's memory need follows the object count, about 28.25 bytes per object plus about 1,000 per class by its own estimate, and its documentation advises parsing large dumps from the command line on a bigger machine and opening the result elsewhere [Doc: Eclipse MAT, Memory Analyzer Configuration](https://github.com/eclipse-mat/mat/blob/master/plugins/org.eclipse.mat.ui.help/tasks/configure_mat.html). A smaller test heap reproducing the leak is often faster still.
- *The top of the dominator tree is a `ConcurrentHashMap` inside a framework class. Is the framework leaking?* Usually not: follow the path to GC roots and look at what the entries are and who put them there. A framework cache keyed by something your code creates per request (a new key object, a lambda, a class loader) grows because of your code, and the fix is on your side.

**Trap to avoid.** Treating retained size as "everything reachable from this object". An object can reach gigabytes and retain almost nothing, because something else also reaches those objects; retained size answers "what would collecting this free?", which is the question a leak fix has to answer.

</details>

<a id="q10-21"></a>
### Q10.21 · Difference · A leak vs a large working set: post-GC occupancy trends, and why "memory is high" proves nothing
<!-- ledger: architect-md-04-09, data-storage-md-01-19, architect-md-04-10 -->

An interviewer shows a dashboard: heap usage at 80–95% of `-Xmx` most of the day. "Is this service leaking? What would you look at to tell a leak from a service that simply needs that much memory, and why does 'memory is high' prove nothing?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** A leak is a set of objects the application still references but will never use again, so it grows without bound; a working set is what the application needs live for its current load, so it is large but bounded. Current heap usage cannot tell them apart, because it includes garbage that the next collection will free, and a JVM is allowed to fill its heap before it collects. The signal is the **floor**: old-generation occupancy *after* the collections that clean the old generation, read as a trend over hours. A leak raises the floor steadily, independent of traffic, until the error; a working set returns to the same floor (or moves with load and comes back down). Confirm a rising floor with two class histograms, which show the class that keeps growing.

**Full explanation.** The JDK's own definition is the starting point: a Java leak is an application that "is unintentionally holding references to objects", and the Troubleshooting Guide warns that `OutOfMemoryError: Java heap space` "does not necessarily imply a memory leak", because a heap too small for the real working set throws it too [Doc: JDK 25 Troubleshooting Guide, Troubleshoot Memory Leaks](https://docs.oracle.com/en/java/javase/25/troubleshoot/troubleshooting-memory-leaks.html). Both cases look the same on a "heap used" graph; they differ in what survives.

| | Leak | Large working set |
|---|---|---|
| What the objects are | referenced, never used again (a cache without a bound, a listener never removed) | in use: sessions, caches with a bound, data being processed |
| Post-collection old-generation floor | rises over hours and days, also at night | level; follows load and comes back down |
| Two class histograms an hour apart | one application class (and its map nodes) grows every time | counts move up and down |
| `OutOfMemoryError` | eventually, whatever the heap size; a bigger heap only delays it | only if the heap is smaller than the peak working set |
| Fix | remove the reference or bound the collection | size the heap from the measured live set, or need less memory |

*Why the floor, and where to read it.* Between collections, usage climbs with every allocation, garbage included, so its peaks mean nothing; what a collection leaves behind is what the application still references. `MemoryPoolMXBean.getCollectionUsage()` returns exactly that, "the memory usage after the Java virtual machine most recently expended effort in recycling unused objects in this memory pool" [Doc: Java 25 API, MemoryPoolMXBean](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/MemoryPoolMXBean.html). Watch the old generation, where long-lived objects end up ([09 §2](09-jvm-garbage-collection.md#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections)), and read it after the collections that actually clean it: full collections, or the old-generation cycles of G1, ZGC and Shenandoah, which the GC log shows with the heap size before and after ([09 §8](09-jvm-garbage-collection.md#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)). Young collections alone are a poor signal: they promote survivors, so the old generation grows between old-generation cleanups even without a leak.

*What the lab showed.* With the same traffic, a child that kept 1 MB of sessions per round raised its old-generation floor by more than half a megabyte every round for ten rounds, while a bounded version moved between about 2.4 and 4.6 MB with no upward trend; the test asserts the rise per round for one and the absence of a trend for the other, never a flat line, because the bounded floor also moves as survivors are compacted [Lab: PostGcOccupancyTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/PostGcOccupancyTest.java). That noise is why one reading proves nothing and a trend over hours does.

*Why "memory is high" proves nothing.* Three different numbers hide behind it. Heap *used* includes garbage until the next collection. Heap *committed* can grow up to `-Xmx` and stay there, simply because the JVM may use it ([09 §8](09-jvm-garbage-collection.md#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)). And a container's memory graph shows the process's resident memory, which includes Metaspace, thread stacks, code cache and direct buffers, none of them in the heap ([§10](#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)). High is normal for all three; only a rising post-collection floor is a leak signal, and only a growing area in NMT is an off-heap one.

**Follow-ups an interviewer will ask.**
- *The floor rises for two hours after each deploy, then stays level. Leak?* No: caches filling up to their bounds, connection pools reaching their size, and reference data loaded on first use all grow after a start and then stop. A leak keeps rising after the warm-up and at night, when traffic is low.
- *The floor is level but close to `-Xmx`, and full collections are frequent. What is it?* A working set too big for the heap: the collector works hard to free little. Size the heap from the measured live set with headroom ([09 §8](09-jvm-garbage-collection.md#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs), [Q09.23](09-jvm-garbage-collection.md#q09-23)), or reduce what is kept per request.
- *What do you alert on?* The post-collection old-generation usage per instance, with a trend rule over hours (a slope, or "higher than the same hour yesterday"), not a threshold on current usage, which fires on every busy minute and on every healthy instance that likes to fill its heap.

**Trap to avoid.** Calling a leak from one high reading, or ruling one out from one normal reading. Both need the same thing: the floor after old-generation collections, compared over hours.

</details>

<a id="q10-22"></a>
### Q10.22 · Production scenario · Memory grows for four days, then `OutOfMemoryError`: the leak hunt from histograms to a heap-dump diff
<!-- ledger: architect-md-04-12, architect-md-04-14, architect-md-04-01 -->

An order service runs 12 pods with `-Xmx4g`. Every three to four days, pods die one after the other with `java.lang.OutOfMemoryError: Java heap space`, always in the evening. The heap graph is a saw-tooth whose low points rise a little every day. The team's proposals are a nightly restart and `-Xmx8g`. Walk through the hunt: what you check, what you capture, how you find the culprit, and what you do about the restart and the bigger heap.

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** First confirm it is a leak and not a working set: the old-generation floor after collections, over the four days, rises steadily, also at night. Then find *what* grows: two class histograms an hour apart on one pod show the application class whose count only rises. Then find *who holds it*: a live heap dump from a pod taken out of traffic, its dominator tree, the accumulation point, and the path to GC roots, which names the field that keeps adding. The usual owners are a cache or static map without a bound, listeners never removed, `ThreadLocal`s on pooled threads, class loaders kept after a redeploy, and per-request state stored in something long-lived. Fix the reference or bound the collection, and prove it by the floor going flat. The restart and the bigger heap are stopgaps with an end date: they change when the error arrives, not whether.

**Full explanation.**

*What the symptoms say.* "Java heap space" names the heap, not native memory or Metaspace ([§9](#9-outofmemoryerror-kinds-and-what-each-one-means)). Days to failure, rising low points and a failure in the evening (the daily peak adds its working set to the leak) fit a slow leak; this is the "managed memory is a leaky abstraction" pattern of [§11](#11-a-troubleshooting-playbook-cpu-spikes-slow-leaks-and-peak-hour-oom): the collector hides the growth for days, collects more often as the free space shrinks, and only then does the error arrive.

*Hypotheses, ranked.*

1. A leak through a long-lived collection that only grows (a cache keyed by something that is never repeated, a static map of "active" things that are never removed).
2. Listeners or callbacks registered per request or per connection and never removed ([Q01.26](01-java-oop-fundamentals.md#q01-26)).
3. `ThreadLocal` values set on pooled threads and never removed, which live as long as the pool's threads ([11 § 11](11-concurrency-threads-and-jmm.md#11-threadlocal-per-thread-state-leaks-in-pools-and-inheritablethreadlocal)).
4. A working set that grew with the data (more products, larger carts): bounded, but now larger than the heap at the peak.

Class-loader leaks after a redeploy would show `Metaspace` errors rather than (or before) heap space ([Q08.18](08-jvm-memory-and-class-loading.md#q08-18)), and interned strings are not a suspect by themselves: in HotSpot 25 an interned string that nothing references is collected [Lab: InternedStringTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/InternedStringTest.java).

*Evidence, cheapest first, from one pod.*

1. **The floor.** Old-generation occupancy after old-generation collections, per pod, over the four days, from the GC log or the metric ([Q10.21](#q10-21)). Rising also overnight separates 1–3 from 4; level overnight and only higher at the peak points at 4 [Lab: PostGcOccupancyTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/PostGcOccupancyTest.java).
2. **Two class histograms an hour apart**, under traffic, `jcmd <pid> GC.class_histogram` (each is a full collection and a heap walk with the application stopped, so a few seconds on a 4 GB heap is the price, [§5](#5-the-diagnostic-command-line-tools-jcmd-jstack-jmap-jstat-and-jinfo)). Sort the difference by instance count and skip the JDK containers at the top: in the lab's leak, the cache-entry class grew by exactly the 20,000 entries added, `HashMap$Node` by at least as many, and `[B` stayed first by bytes [Lab: HistogramGrowthTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/HistogramGrowthTest.java). The growing application class names the type that leaks.
3. **One live heap dump** of a pod taken out of traffic (the dump stops the application for the whole walk, [§5](#5-the-diagnostic-command-line-tools-jcmd-jstack-jmap-jstat-and-jinfo) Production scenario), late in its cycle so the leak dominates: `jcmd <pid> GC.heap_dump -gz=1 /diagnostics/dumps/orders-%p.hprof`. Live is enough: a leaked object is reachable by definition [Lab: HeapDumpsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/HeapDumpsTest.java). If the policy of [Q10.19](#q10-19) was in place, the dump written at the last OOM is already on the volume.
4. **In the analyser**, the growing class's owner: the dominator tree's top entry retaining a large share, its accumulation point, and the path to GC roots without weak and soft references ([Q10.20](#q10-20)). The answer has the form "`OrderEvents.LISTENERS` (static) → `ArrayList` → `Object[]` → 1.8 million `OrderListener` lambdas", which names a line of code [Lab: DominatorTreeTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/DominatorTreeTest.java).

*The comparison over days.* If one dump is not conclusive (a big cache that is legitimately large), take a second a day later and compare aggregates: the suspect's retained size and the growing class's count should have grown by about the same daily amount the floor did. Object-by-object diffs are meaningless across dumps, because ids are addresses [Doc: Eclipse MAT, Comparing Objects](https://github.com/eclipse-mat/mat/blob/master/plugins/org.eclipse.mat.ui.help/tasks/comparingdata.html).

*Fix.* Remove the reference at the end of its life (unregister the listener on close, `ThreadLocal.remove()` in a `finally`), key caches by what actually repeats, and give every long-lived collection a bound: a maximum size, an expiry, or both. The proof is the next days' floor: level, as in the lab's bounded run [Lab: PostGcOccupancyTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s08/PostGcOccupancyTest.java).

*The restart and the bigger heap.* Both are acceptable *stopgaps* while the hunt runs, with a date to remove them, because they keep users served. Neither is a fix: the leaking reference is still in the code, so a restart only resets the clock (and a missed restart or a traffic spike brings the error back at an unplanned hour), and `-Xmx8g` moves the failure from day four to about day eight, with longer old-generation collections before it and twice the memory request per pod ([§8](#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)). Worse, a restart schedule destroys the evidence every night; keep one pod unrestarted, or out of rotation, so the leak can be observed.

*Prevention and what to monitor.* The post-collection old-generation floor per pod with a trend alert ([Q10.21](#q10-21)); `HeapDumpOnOutOfMemoryError` to a volume in every launch command ([Q10.19](#q10-19)); a code-review rule that every long-lived collection has a bound and every registration has a matching removal; and a soak test (hours at steady load) in the release pipeline, which shows a rising floor before production does.

**Follow-ups an interviewer will ask.**
- *Why not just take a heap dump at the first sign and skip the histograms?* A dump of a 4 GB heap stops the pod for the whole walk and writes a file about the heap's size, and the analyser needs memory per object ([Q10.20](#q10-20)); two histograms cost two shorter pauses and a few kilobytes, and they tell you which class to look for in the dump. The dump answers the question the histograms cannot: who holds it.
- *The histogram's fastest-growing class is `byte[]`. Now what?* Look further down: `byte[]` is behind every `String` and buffer, so it grows with any leak. The application class growing in step with it, or the dominator of those arrays in the dump, is the lead ([§8](#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)).
- *Can JFR find a leak without a dump?* Partly: its `jdk.OldObjectSample` event samples objects that survive, with "the time of allocation, the allocation stack trace, and the path back to the GC root" [Doc: JDK 25 Troubleshooting Guide, Troubleshoot Memory Leaks](https://docs.oracle.com/en/java/javase/25/troubleshoot/troubleshooting-memory-leaks.html). It is cheap enough for production and names where leaked objects were allocated, which a dump does not.

**Trap to avoid.** Closing the incident with the nightly restart. The graph will look healthy for months, the leak keeps growing every day inside each restart window, and the first traffic peak that compresses four days into two brings the error back with no evidence collected.

</details>


<a id="q10-23"></a>
### Q10.23 · Concept · `OutOfMemoryError` kinds: each message, which memory ran out, and the first evidence to collect
<!-- ledger: architect-md-04-16, honeywell-optum-md-01-81, architect-md-04-17, architect-md-04-18, architect-md-04-19, architect-md-04-20, architect-md-04-22 -->

An interviewer asks: "A service logs `java.lang.OutOfMemoryError` at peak hour, but the heap graph looks normal. What kinds of `OutOfMemoryError` are there, which memory does each one mean, and what do you collect first for each? Why does the heap graph not settle it?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** `OutOfMemoryError` means "an allocation failed in *one* of the JVM's memory areas", and the text after the colon names the area. In HotSpot 25 there are seven messages: `Java heap space` and `GC overhead limit exceeded` (the heap; the second only from the Parallel collector), `Metaspace` and `Compressed class space` (class metadata, native memory), `Cannot reserve N bytes of direct buffer memory (allocated: A, limit: L)` (direct buffers), `unable to create native thread` (an operating-system thread), and `Requested array size exceeds VM limit` (an impossible array length, no memory involved). A normal heap graph with an `OutOfMemoryError` therefore points at one of the non-heap kinds. Read the message, then how the process ended, then collect the evidence for *that* area: the post-GC trend and a heap dump for the heap; class load and unload counts for Metaspace; the `direct` buffer pool for direct memory; the thread count and a thread dump for threads; the stack trace for the array length.

**Full explanation.** The JVMS says only *when* the error is thrown (the heap, the method area, a thread's stacks cannot get memory); the messages, the areas' limits and the flags are HotSpot's and the JDK's [Doc: JVMS 25 §2.5.3](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5.3) [Src: HotSpot jdk-25-ga, universe.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/memory/universe.cpp). [§9](#9-outofmemoryerror-kinds-and-what-each-one-means) has the full table with the mechanism behind each line; what an interviewer wants is the reading order and the first move per kind:

| Message starts with | The store that is empty | First evidence | Common wrong move |
|---|---|---|---|
| `Java heap space` | the Java heap | old-generation occupancy after collections (a trend), two class histograms, then a heap dump ([§8](#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)) | a bigger heap for a leak: it moves the date |
| `GC overhead limit exceeded` | the heap, reported early | the same as above; the GC log's back-to-back full collections | `-XX:-UseGCOverheadLimit`, which only delays `Java heap space` |
| `Metaspace` / `Compressed class space` | class metadata | loaded vs unloaded class counts over time, the class loaders in a heap dump ([Q08.18](08-jvm-memory-and-class-loading.md#q08-18)) | a bigger heap: metadata is not in it |
| `Cannot reserve … direct buffer memory` | direct buffers | the `direct` buffer pool's count and bytes; the limit `L` printed in the message | a heap dump, which shows only the small buffer objects |
| `unable to create native thread` | a native thread: memory for its stack, or a process or container limit on tasks | the live thread count, a thread dump, the `[os,thread]` warning lines before the error | a bigger heap, which leaves less memory for stacks |
| `Requested array size exceeds VM limit` | nothing: one length is impossible | the stack trace, which names the allocation | any memory flag |

Three corrections to answers that circulate widely:

- **Direct memory is not independent of `-Xmx`.** When `-XX:MaxDirectMemorySize` is not set, the JDK uses `Runtime.maxMemory()`, the maximum heap, as the limit [Src: JDK 25, jdk.internal.misc.VM](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/jdk/internal/misc/VM.java); the lab's child printed its `maxMemory()` and then a direct-buffer error whose `limit:` was exactly that number [Lab: OomMessagesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/OomMessagesTest.java). So the error happens "while the heap is half empty", yet raising `-Xmx` raises the direct limit with it.
- **`GC overhead limit exceeded` is a Parallel-collector message.** In HotSpot 25 only Parallel runs the check, after five consecutive full collections that each spend more than 98% of the time and recover less than 2% of the heap [Src: HotSpot jdk-25-ga, gcOverheadChecker.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/gcOverheadChecker.cpp). Under G1, the usual default, the same situation ends with `Java heap space`. It is a heap error, not "a slow GC".
- **A thread's stack is reserved, then committed as it is used.** `-Xss` (1024 KB on Linux/x64) is the reservation; in the lab 200 idle threads committed about 104 KB each [Lab: NativeMemoryTrackingTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/NativeMemoryTrackingTest.java). So `unable to create native thread` is more often a limit on the *number* of tasks (a per-user or per-process limit, or the cgroup's `pids.max`, where every thread counts [Doc: Linux kernel, Control Group v2](https://github.com/torvalds/linux/blob/master/Documentation/admin-guide/cgroup-v2.rst)) than a lack of memory; thread-per-request code and unbounded pools reach it first ([Q13.11](13-concurrency-executors-and-completablefuture.md#q13-11)).

*Why "read the message and the exit code first".* The same class name covers six different fixes, and the way the process ended adds what the message cannot: exit code 3 with `Terminating due to java.lang.OutOfMemoryError: …` means `-XX:+ExitOnOutOfMemoryError` fired; exit code 1 with a stack trace means the error reached the top of `main`; no exit at all means it ended one thread or one task and the process carries on half alive; and exit code 137 with no message is not a Java error at all, but the kernel ([Q10.25](#q10-25)) [Lab: OomFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/OomFlagsTest.java) [Lab: PoolOomTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/PoolOomTest.java) [Lab: KillSignalTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/KillSignalTest.java).

*Why the heap graph does not settle it.* The heap graph covers one area of five. Metaspace, direct buffers and thread stacks are native memory outside it, and an impossible array length never touches memory at all. "Heap normal, OOM at peak" is the signature of the areas that grow with concurrency rather than with data: more requests in flight hold more I/O buffers and more threads ([§11](#11-a-troubleshooting-playbook-cpu-spikes-slow-leaks-and-peak-hour-oom), drill 3).

**Follow-ups an interviewer will ask.**
- *Which kinds do `-XX:+HeapDumpOnOutOfMemoryError` and `-XX:+ExitOnOutOfMemoryError` react to?* Only those HotSpot detects itself: heap, GC overhead, Metaspace, compressed class space and array size. The direct-buffer error is thrown by Java code in `java.nio.Bits` and the thread error by the thread-start code, so neither flag fires for them; in the lab, those two children ended with exit code 1 and an ordinary stack trace with `ExitOnOutOfMemoryError` set [Lab: OomFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/OomFlagsTest.java).
- *The log has the class name but no message and no stack trace. Which kind is it?* Probably the heap: when the heap is full, printing the report needs memory too, and the lab's child printed only `Exception: java.lang.OutOfMemoryError thrown from the UncaughtExceptionHandler in thread "main"` [Lab: OomMessagesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/OomMessagesTest.java). Confirm with the GC log's last lines, which the JVM writes without the Java heap.
- *Can application code throw `OutOfMemoryError` with its own message?* Yes, it is an ordinary `Error` with a public constructor, and some libraries do; that is why a classifier needs an "unknown: read the stack trace" branch, as the lab's `OomKind` has [Lab: OomKindTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/OomKindTest.java).

**Trap to avoid.** Answering "`OutOfMemoryError` means the heap is full, so increase `-Xmx`". Five of the seven messages name something else, and for direct buffers in a container a bigger heap raises the worst-case footprint twice over ([Q10.25](#q10-25)).

</details>

<a id="q10-24"></a>
### Q10.24 · Output · Which `OutOfMemoryError` message does each of these four programs end with?
<!-- ledger: architect-md-04-18, architect-md-04-19 -->

Each program below runs alone in its own Java 25 JVM (64-bit Linux, default collector G1) with the flags in its comment, and its error escapes `main`. Which `OutOfMemoryError` message does each one end with? For A, also say what the numbers in the message will be.

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m10/outputs/Q10_24.java
    // A · java -Xmx32m: every response still in flight keeps a 1 MiB direct buffer.
    static void responses() {
        System.out.println("maxMemory=" + Runtime.getRuntime().maxMemory());
        while (true) {
            KEPT.add(ByteBuffer.allocateDirect(1024 * 1024));
        }
    }

    // B · java -Xmx512m -XX:MaxMetaspaceSize=24m: one generated class per tenant, kept for the life of the process.
    static void tenants() throws ReflectiveOperationException {
        byte[] template = classBytes(TenantRules.class);
        MethodHandles.Lookup lookup = MethodHandles.lookup();
        while (true) {
            KEPT.add(lookup.defineHiddenClass(template, false).lookupClass());
        }
    }

    // C · java -Xmx3g: a frame whose header announces 0x7fffffff bytes (a corrupt or hostile length).
    static void frame() throws IOException {
        byte[] wire = {0x7f, (byte) 0xff, (byte) 0xff, (byte) 0xff};
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(wire));
        int length = in.readInt();
        byte[] payload = new byte[length];
        in.readFully(payload);
    }

    // D · java -Xmx128m: one export loads 200 MiB of row ids in a single array.
    static void export() {
        long[] rowIds = new long[25 * 1024 * 1024];
        KEPT.add(rowIds);
    }
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Each program ends with `Exception in thread "main" java.lang.OutOfMemoryError: ` followed by:

```text
A  Cannot reserve 1048576 bytes of direct buffer memory (allocated: 33554432, limit: 33554432)
B  Metaspace
C  Requested array size exceeds VM limit
D  Java heap space
```

A's `limit` is whatever A printed as `maxMemory` (33554432 under G1 with `-Xmx32m` in the lab), because without `-XX:MaxDirectMemorySize` the direct limit *is* the maximum heap; `allocated` is the 32 buffers that fit. B fails in class metadata, which the 512 MB heap does not cover. C asks for a length above HotSpot's array limit, so the JVM refuses it before looking for memory, although a 3 GB heap could hold 2 GB. D asks for one object bigger than the whole heap: a legal length, not enough heap.

**Full explanation.** The test runs each program in a child JVM with exactly these flags and asserts each line, and for A that `limit` equals the printed `maxMemory` and that `allocated` is within one buffer of it; it never asserts the numbers themselves, which depend on the collector's `maxMemory()` [Lab: Q10OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/outputs/Q10OutputsTest.java). The reasoning, program by program:

1. **A, direct buffers.** `allocateDirect` reserves against `java.nio.Bits`' limit, and when no limit is set the JDK takes `Runtime.maxMemory()` [Src: JDK 25, jdk.internal.misc.VM](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/jdk/internal/misc/VM.java). Under G1 with `-Xmx32m`, `maxMemory()` printed 33554432 (32 MiB) in the lab, so 32 buffers of 1 MiB fit and the 33rd is refused after the GC-and-retry loop ([§9](#9-outofmemoryerror-kinds-and-what-each-one-means)) [Src: JDK 25, java.nio.Bits](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/nio/Bits.java). The heap holds only 32 small `DirectByteBuffer` objects; the 32 MiB are outside it. This is the belief that direct memory is independent of `-Xmx`, corrected: the error happens with an almost empty heap, and yet the limit came from `-Xmx`.
2. **B, Metaspace.** Each `defineHiddenClass` call creates a new class with its own metadata, and the `Class` objects kept in the list keep that metadata alive; with `MaxMetaspaceSize=24m` the metadata area fills while the 512 MB heap stays almost empty [Src: HotSpot jdk-25-ga, metaspace.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/memory/metaspace.cpp). In a real service, the same shape is a framework that generates a class per tenant, script or proxy and never lets its class loader go ([Q08.18](08-jvm-memory-and-class-loading.md#q08-18)). The flag is what makes it fail fast in the lab; with the default, which is unlimited, the same program grows native memory until a container limit or the machine stops it ([Q10.25](#q10-25)).
3. **C, array length.** HotSpot checks the requested length against a per-type maximum before it allocates. The maximum is `Integer.MAX_VALUE` minus the array header in heap words, rounded down [Src: HotSpot jdk-25-ga, arrayOop.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/oops/arrayOop.hpp): with the default 16-byte header that is two words, so the largest `byte[]` is `Integer.MAX_VALUE - 2` (a manual probe on 2026-12-15 allocated `byte[2147483645]` under `-Xmx3g` and was refused `byte[2147483646]`). `0x7fffffff` is above it, so the message is about the length, and the heap size never enters into it.
4. **D, one huge request.** 25 × 1024 × 1024 longs are 200 MiB, a perfectly legal length, in a 128 MB heap. The collector cannot make room for an object larger than the heap, so the allocation fails with `Java heap space`, and the stack trace is printed in full because the heap is otherwise empty [Src: HotSpot jdk-25-ga, memAllocator.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/memAllocator.cpp).

C and D make the pair interviewers like: "bigger than the heap" is `Java heap space`, "longer than the VM allows" is `Requested array size exceeds VM limit`, whatever the heap size.

**Follow-ups an interviewer will ask.**
- *Would `-XX:+ExitOnOutOfMemoryError` change the last line of each program?* For B, C and D yes: the JVM prints `Terminating due to java.lang.OutOfMemoryError: <message>` and exits with 3. For A no: the direct-buffer error is a plain Java `throw`, so the flag never fires and A still ends with the stack trace and exit code 1 [Lab: OomFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/OomFlagsTest.java).
- *What changes for A with `-Xmx64m`?* The limit doubles with the heap, and twice as many buffers fit, so the process's worst case grows by the heap increase twice. With `-XX:MaxDirectMemorySize=8m` the ninth buffer would fail whatever the heap size, which is the reason to set it explicitly ([§10](#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)).
- *How should C's code have been written?* Validate the length against the protocol's maximum frame size before allocating, and reject the frame; a hostile peer can otherwise request a 2 GB allocation per connection. [06](06-java-exceptions-strings-io.md) owns input validation in I/O code.

**Trap to avoid.** Predicting `Java heap space` for A because the heap is small, or "no error, direct memory is unlimited by default". Both miss that the default limit is copied from the heap.

</details>

<a id="q10-25"></a>
### Q10.25 · Difference · OOMKilled (exit 137) vs a Java `OutOfMemoryError`: who stops the process and what evidence each leaves
<!-- ledger: architect-md-04-21, architect-md-08-18, architect-md-04-23 -->

An interviewer asks: "A Kubernetes pod running a Java service restarts. One engineer says 'Java ran out of memory'; the pod status says `OOMKilled`, exit code 137. What is the difference between that and a Java `OutOfMemoryError`, who stops the process in each case, what evidence does each leave, and why can raising `-Xmx` make one of them worse?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** A Java `OutOfMemoryError` is the JVM refusing one allocation in one of its areas: an error object is thrown in one thread, with a message that names the area, and the process may well keep running. `OOMKilled` is the Linux kernel enforcing the container's memory limit on the *whole process*: the OOM killer sends `SIGKILL`, which cannot be caught, so no Java code runs, and the exit code is 128 + 9 = 137. The first leaves a message, a stack trace, and whatever the `-XX:…OnOutOfMemoryError` flags write; the second leaves only the exit code, the termination reason and the resident-memory graph. Raising `-Xmx` after an `OOMKilled` makes the next kill come sooner, because the heap was not what crossed the limit and a bigger heap leaves less room for everything else.

**Full explanation.** Side by side:

| | Java `OutOfMemoryError` | `OOMKilled` (exit 137) |
|---|---|---|
| Who decides | the JVM (or the JDK's `java.nio.Bits` for direct buffers) | the kernel's OOM killer, for the cgroup's `memory.max` [Doc: Linux kernel, Control Group v2](https://github.com/torvalds/linux/blob/master/Documentation/admin-guide/cgroup-v2.rst) |
| Which limit | one area's: `-Xmx`, `MaxMetaspaceSize`, the direct limit, thread limits ([§9](#9-outofmemoryerror-kinds-and-what-each-one-means)) | the container's, on everything the process has resident ([§10](#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)) |
| What happens | an error thrown in the allocating thread; the process ends only if no non-daemon thread is left or a flag ends it | `SIGKILL`; the process ends at once |
| Exit code | 1 if the error ends `main`; 3 with `-XX:+ExitOnOutOfMemoryError`; none if the process carries on [Lab: OomFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/OomFlagsTest.java) [Lab: PoolOomTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/PoolOomTest.java) | 137, reason `OOMKilled` in the pod status [Doc: Kubernetes docs, Assign Memory Resources](https://kubernetes.io/docs/tasks/configure-pod-container/assign-memory-resource/) |
| Java code that still runs | the `catch` blocks and `finally` blocks up the stack; shutdown hooks on a normal exit | none: no hooks, no `finally`, no log flush [Lab: KillSignalTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/KillSignalTest.java) |
| Evidence left | the message (it names the area), the stack trace, the heap dump and `Terminating`/`Aborting` line if the flags are set | the exit code and reason, the last log lines (cut off), resident memory per pod from metrics; NMT only if it was queried before the kill |
| What a bigger `-Xmx` does | fixes a working set that outgrew the heap; delays a leak; nothing for the non-heap kinds | worse: the limit is unchanged, and the heap, plus a direct limit that follows it, takes more of it |

*Where 137 comes from.* A Unix process that dies from a signal is reported as 128 plus the signal number; the JDK itself documents the convention ("the best value to return is 0x80 + signal number, because that is what all Unix shells do") [Src: JDK 25, ProcessHandleImpl_unix.c](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/unix/native/libjava/ProcessHandleImpl_unix.c). `SIGKILL` is 9, hence 137. In the lab, a child JVM with a shutdown hook was killed with `SIGKILL` and exited with 137 without running the hook; sent `SIGTERM` instead, it ran the hook and exited with 143 (128 + 15) [Lab: KillSignalTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/KillSignalTest.java). So 137 alone only says "killed by `SIGKILL`"; the `OOMKilled` reason says the kernel's memory enforcement sent it. An exit code of 143 is a `SIGTERM` stop that the JVM handled, a different story ([§10](#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)'s decision tree); how Kubernetes stops pods for probes and deploys is [49](49-containers-kubernetes-and-aws.md)'s.

*Why memory kills and CPU only throttles.* A CPU limit is a quota of time per period, so a process over it is made to wait (`nr_throttled` in the cgroup's `cpu.stat`); memory already handed out cannot be taken back that way, so when reclaim fails the kernel kills [Doc: Linux kernel, Control Group v2](https://github.com/torvalds/linux/blob/master/Documentation/admin-guide/cgroup-v2.rst). That asymmetry is why a memory limit needs headroom and a CPU limit needs measurement ([49](49-containers-kubernetes-and-aws.md) has the requests-and-limits side).

*Why raising `-Xmx` makes the kill worse.* The process's resident memory is the heap plus Metaspace, code cache, thread stacks, GC structures, direct buffers and native libraries; in the lab's small JVM the heap was half of the committed total [Lab: NativeMemoryTrackingTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/NativeMemoryTrackingTest.java). With the container limit fixed, every megabyte added to the heap is a megabyte less for the others, and with no `MaxDirectMemorySize` the direct-buffer limit rises by the same amount [Src: JDK 25, jdk.internal.misc.VM](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/jdk/internal/misc/VM.java). The right moves go the other way: measure the non-heap part with NMT, cap direct memory and Metaspace, and give the heap what is left ([Q10.27](#q10-27)).

**Follow-ups an interviewer will ask.**
- *Can the JVM warn before the kernel kills it?* Not by itself: nothing in the JVM watches the cgroup's usage against its limit, and the kill gives no notice. Watch resident memory per pod against the limit as a metric, and set explicit limits for the non-heap areas so their growth ends in a Java error with a message instead of a kill ([§10](#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)).
- *The pod shows `OOMKilled`, but the log ends with `Terminating due to java.lang.OutOfMemoryError`. Which was it?* The JVM's line came first: with `ExitOnOutOfMemoryError` the process exits with 3, and Kubernetes reports 3, not 137 [Lab: OomFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/OomFlagsTest.java). If the status really says 137, the process was still alive after that line (a JVM without the flag), and the kernel killed it later; read the timestamps.
- *Why is there no heap dump although `-XX:+HeapDumpOnOutOfMemoryError` is set?* Because no `OutOfMemoryError` happened: the dump flag reacts to the JVM's own detection, and a `SIGKILL` gives the JVM no chance to act.

**Trap to avoid.** Searching the logs for `OutOfMemoryError` after a 137, finding nothing, and concluding "not a memory problem". The absence of the error *is* the signature of a kernel kill; the evidence is resident memory, not the heap.

</details>

<a id="q10-26"></a>
### Q10.26 · Concept · Native Memory Tracking: summary, detail, baseline and diff, and what NMT cannot see
<!-- ledger: architect-md-04-15 -->

An interviewer asks: "What is Native Memory Tracking, how do you turn it on, what do `summary`, `detail`, `baseline` and `summary.diff` give you, what does it cost, and what memory does it never show? And if the heap is flat while the process grows, would NMT find a `ThreadLocal` leak?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** NMT is HotSpot's ledger of the native memory the JVM itself allocates, by area: Java heap, class metadata, threads, code cache, GC structures, compiler, symbols, `Other` (where direct buffers land) and more. It is chosen at start-up with `-XX:NativeMemoryTracking=summary` or `=detail` and cannot be switched on later; `jcmd <pid> VM.native_memory summary` prints reserved and committed sizes per area, `detail` adds memory regions and native call sites, and `baseline` followed by `summary.diff` (or `detail.diff`) shows what *changed*, which is what a growth hunt needs. Oracle puts its cost at 5–10% of performance. It never sees memory that native libraries allocate themselves, and its call stacks are native stacks, so they name JVM functions, not your Java methods. A `ThreadLocal` leak is a *heap* leak: NMT shows it only as a fuller `Java Heap`, and a heap dump finds it.

**Full explanation.** [§10](#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking) shows the summary of a real JVM and the budget built from it; this answer covers the four commands, the two levels, and the limits.

*Turning it on.* `-XX:NativeMemoryTracking=off|summary|detail`, `off` by default [Doc: java man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html). A JVM started without it answers `VM.native_memory summary` with `Native memory tracking is not enabled`, and a JVM started with `summary` answers `detail` with `Detail tracking is not enabled`; in both cases `jcmd` exits with 0, so a script must read the text [Lab: NativeMemoryTrackingTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/NativeMemoryTrackingTest.java) [Lab: Q10OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/outputs/Q10OutputsTest.java). The level is therefore a deployment decision: `summary` on a canary or on every instance where native growth has been a problem, `detail` in a reproduction.

*The commands* [Doc: jcmd 25 man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html):

| Command | What it prints | When to use it |
|---|---|---|
| `summary` | per area: reserved and committed, plus counts (classes, threads) | the first look; the budget at peak |
| `detail` | the summary, then a virtual memory map (each reserved region, what it is for, and the native call stack that reserved it) and the malloc call sites with their sizes | finding *which JVM code* holds an area's memory |
| `baseline` | nothing but `Baseline taken`; stores the current numbers | once the service is warm |
| `summary.diff` / `detail.diff` | the same reports, each value followed by its change since the baseline | at peak, or hours later: the area that grew is the lead |

A `detail` report from the lab's 64 MB-heap child had two sections after the summary, `Virtual memory map:` and `Details:`, the latter with entries such as a `G1CollectedHeap` initialization stack followed by `(malloc=4096KB tag=GC #4)` (manual run, 2026-12-15).

*Reading a diff.* The lab took a baseline, made its child allocate 64 direct buffers of 1 MiB, and ran `detail.diff`. Exactly one call site carried the growth, `(malloc=… type=Other +65544KB …)` in the run observed, and its frames were native code only: no `ByteBuffer`, no application class [Lab: Q10OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/outputs/Q10OutputsTest.java). That is the important limit of `detail`: NMT records where the *JVM* allocated, and the Java code that asked for it is not on that stack. To get from "`Other` grew by 64 MiB" to a line of Java code, switch tools: the `direct` buffer pool confirms what kind of memory it is ([§9](#9-outofmemoryerror-kinds-and-what-each-one-means)), and a heap dump shows the `DirectByteBuffer` objects and the path that keeps them alive ([§8](#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)).

*What NMT cannot see.* "NMT doesn't track memory allocations by non-JVM code" [Doc: Java 25 Troubleshooting Guide, Native Memory Tracking](https://docs.oracle.com/en/java/javase/25/troubleshoot/diagnostic-tools.html#GUID-1F53A50E-86FF-491D-A023-8EC4F1D1AC77): a JNI library, a compression or TLS library with its own allocator, or `malloc` called through the FFM API. In the lab, 64 MiB taken with `malloc` through FFM raised the RSS by at least 90% of that, while NMT's committed total grew by less than half of it [Lab: NativeMemoryTrackingTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/NativeMemoryTrackingTest.java). Memory the C allocator keeps after the JVM frees it is invisible in the same way ([Q08.04](08-jvm-memory-and-class-loading.md#q08-04)). The signal for both is the gap between RSS and NMT's committed total, which must be plotted over time. And committed is not resident: a fresh child had 134,058 KB committed and 41,424 KB resident, because pages count only once written ([§10](#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)).

*The `ThreadLocal` part.* The source behind this question mixes two different leaks. A `ThreadLocal` value lives in the owning thread's `ThreadLocalMap`, a heap object, so values left on pooled threads grow the *heap* ([11 § 11](11-concurrency-threads-and-jmm.md#11-threadlocal-per-thread-state-leaks-in-pools-and-inheritablethreadlocal)); NMT would show at most a larger `Java Heap` committed size, and the tool that finds it is a heap dump's path to GC roots, which ends at the thread ([Q10.20](#q10-20)). "Heap flat, RSS growing" is the opposite case: an area outside the heap, which is exactly what NMT is for, and [Q10.27](#q10-27) is that hunt.

*The cost.* Oracle states that NMT "will result in a 5-10 percent JVM performance drop" and adds two machine words of header to every `malloc` [Doc: Java 25 Troubleshooting Guide, Native Memory Tracking](https://docs.oracle.com/en/java/javase/25/troubleshoot/diagnostic-tools.html#GUID-1F53A50E-86FF-491D-A023-8EC4F1D1AC77); NMT reports its own memory as the `Native Memory Tracking` category. `detail` costs more, because it records a native stack per call site. Treat the published range as a starting estimate and measure on your own workload.

**Follow-ups an interviewer will ask.**
- *NMT's committed total is above the pod's RSS. Is NMT wrong?* No: committed memory becomes resident only when its pages are written, so a fresh JVM commits more than it uses; the lab showed it in every run [Lab: NativeMemoryTrackingTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/NativeMemoryTrackingTest.java). Compare *changes* over time, not the two absolute numbers.
- *Which NMT category grows when the number of threads grows?* `Thread`, with the thread count and the stacks' reserved and committed sizes; in the lab, 200 new threads added 200 to the count, at least 200 × 1024 KB to the stacks' reserved size and less than a quarter of that to their committed size [Lab: NativeMemoryTrackingTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/NativeMemoryTrackingTest.java).
- *Can JFR replace NMT?* For the Java side of the story partly (allocation profiles, the `direct` pool through JMX), but not for the JVM's own areas by category; NMT is the only per-area ledger HotSpot keeps ([§6](#6-profiling-with-jdk-flight-recorder-and-mission-control)).

**Trap to avoid.** Planning to "turn NMT on when the problem happens". It is a start-up flag, so the instance that grows tonight has to have been started with it, and a restart to add it also resets the growth you wanted to see.

</details>

<a id="q10-27"></a>
### Q10.27 · Production scenario · The heap is flat but RSS grows until the pod is OOMKilled at peak hour: hunting off-heap growth
<!-- ledger: architect-md-04-15, architect-md-04-23, architect-md-04-24, architect-md-08-05, architect-md-08-27 -->

A notification gateway runs in pods with a 1 GiB memory limit and `-XX:MaxRAMPercentage=60 -XX:+HeapDumpOnOutOfMemoryError`. Every evening at the traffic peak, two or three pods restart: `OOMKilled`, exit code 137. There is no `OutOfMemoryError` in any log and no heap dump. The heap graph is flat at about 350 MB after each collection; the pods' memory graph climbs from 700 MB in the morning to the limit at the peak, and falls back after a restart. The team wants to raise the limit to 2 GiB. Walk through the diagnosis.

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** A kernel kill with a flat heap means the process grew outside the heap, and peak-hour timing says the growth follows concurrency, not data. Suspects, most likely first: direct buffers (the default limit equals the 614 MiB heap maximum, so heap plus buffers can pass 1 GiB long before any Java error), thread stacks from a pool that grows with load, memory a native library allocates, and memory the C allocator keeps. Confirm on one canary started with `-XX:NativeMemoryTracking=summary`: a baseline in the morning and `summary.diff` at the peak name the JVM area that grew, and RSS growing more than NMT's total points at native code. Fix by bounding the source and setting explicit limits that fit the budget (`MaxDirectMemorySize`, a bounded pool), then size the heap from the measured non-heap memory. Doubling the limit with the same percentage doubles the heap and the default direct limit with it, so it buys little.

**Full explanation.**

*What the symptoms say.* Exit code 137 with `OOMKilled` and no `OutOfMemoryError` is the kernel enforcing the container's limit on resident memory ([Q10.25](#q10-25)); the dump flag never fired because the JVM never failed an allocation. The heap's post-collection floor is flat at 350 MB, so this is not a heap leak ([Q10.21](#q10-21)). The rise from 700 MB to 1 GiB happens during the day and resets with the restart: something outside the heap grows with load and is not given back.

*The budget, before any tool.* `MaxRAMPercentage=60` of 1 GiB gives a heap maximum of about 614 MiB ([09 §8](09-jvm-garbage-collection.md#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)). With no `MaxDirectMemorySize`, the direct-buffer limit is the same 614 MiB [Src: JDK 25, jdk.internal.misc.VM](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/jdk/internal/misc/VM.java) [Lab: OomMessagesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/OomMessagesTest.java). Add Metaspace, code cache, GC structures and threads, and the JVM is *allowed* to use far more than 1 GiB; the Java errors that would explain the growth can never fire, because the kernel's limit comes first.

*Hypotheses, ranked for a gateway at peak.*

1. **Direct buffers.** Network I/O libraries keep response and request bytes in direct buffers; a slower downstream at the peak means more requests in flight and more buffers held.
2. **Thread stacks.** A pool without a maximum, or a thread per connection, adds threads with traffic; each commits the stack pages it touches.
3. **Native libraries.** A compression, TLS or image library with its own allocator, or code calling the C library through FFM or JNI.
4. **The C allocator keeping freed memory** in its arenas, so RSS does not fall when the JVM frees ([Q08.04](08-jvm-memory-and-class-loading.md#q08-04)).
5. **Metaspace**, if classes are generated per request (less likely here, since it would not fall back between peaks without a restart).

*The evidence that separates them, on one canary pod.*

| Evidence | How | It points at |
|---|---|---|
| NMT `summary.diff` against a morning baseline, taken at the peak | `-XX:NativeMemoryTracking=summary` at start-up; `jcmd <pid> VM.native_memory baseline`, then `summary.diff` | `Other` grows: direct buffers (1); `Thread` grows with its count: threads (2); `Metaspace` and `Class`: (5) [Lab: NativeMemoryTrackingTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/NativeMemoryTrackingTest.java) |
| RSS growth vs NMT's committed growth | `VmRSS` from `/proc/<pid>/status` next to the diff's `Total` | RSS grows much more than NMT: outside the JVM's ledger, (3) or (4) [Lab: NativeMemoryTrackingTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/NativeMemoryTrackingTest.java) |
| The `direct` buffer pool over the day | `BufferPoolMXBean` named `direct`, exported as a metric | a curve that follows in-flight requests confirms (1) without NMT [Lab: DirectMemoryGaugeTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/DirectMemoryGaugeTest.java) |
| Thread count and a thread dump at the peak | `ThreadMXBean.getThreadCount()`; `jcmd Thread.print` | hundreds of threads from one pool name the pool (2) ([§7](#7-thread-dumps-states-deadlocks-and-contention)) |

In this incident, suppose the peak diff shows `Other` up by about 300 MB and `Java Heap` unchanged, the `direct` pool's bytes following the requests in flight, and RSS growth matching NMT's: hypothesis 1. Had RSS grown by 300 MB with NMT flat, the next tools would be the operating system's (`pmap` on the process, the allocator's statistics), because NMT cannot see native libraries' memory [Doc: Java 25 Troubleshooting Guide, Native Memory Tracking](https://docs.oracle.com/en/java/javase/25/troubleshoot/diagnostic-tools.html#GUID-1F53A50E-86FF-491D-A023-8EC4F1D1AC77).

*One thing this is not.* A `ThreadLocal` that keeps values on pooled threads is a heap leak: it would raise the post-collection heap floor, and a heap dump would find it, while NMT shows it only as heap ([Q10.26](#q10-26)). A flat heap rules it out here.

*Fix.* Bound the source first: a limit on requests in flight per downstream and timeouts on every call, so buffers cannot pile up without bound ([42](42-resilience-patterns.md)). Then make every area's limit explicit and inside the budget: `-XX:MaxDirectMemorySize` from the measured peak, so that a future excess is a Java error with a message instead of a kill ([§9](#9-outofmemoryerror-kinds-and-what-each-one-means)), `MaxMetaspaceSize`, and bounded pools. Then size the heap from measurement: NMT's committed total minus the heap at the peak is the non-heap part, a headroom covers what NMT cannot see, and the heap gets the rest. With 1024 MiB, a measured 330 MiB outside the heap (including a 128 MiB direct cap) and a 25% headroom, the lab's `HeapBudget` arithmetic gives `MaxRAMPercentage=42`, about 430 MiB of heap, comfortably above the 350 MB floor [Lab: HeapBudgetTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/HeapBudgetTest.java). The 25–30% headroom that team guidelines quote is a starting point, not a measured constant; replace it with the measured gap between RSS and NMT's total once the canary has run a few peaks.

*Why not just 2 GiB.* With `MaxRAMPercentage=60`, a 2 GiB limit makes the heap about 1.2 GiB, and the default direct limit follows it: the process is allowed even more beyond its limit than before, and every pod requests twice the memory. It may postpone the kills if the growth is bounded, and it hides the cause if it is not. A larger limit is a reasonable *result* of the budget method, not a substitute for it.

*Prevention and what to monitor.* Resident memory per pod against its limit, next to the post-collection heap and NMT's committed total from the canary; the `direct` pool and the thread count as metrics; the restart count with exit code and reason, alerting on 137 ([44](44-observability-logging-metrics-slos.md) owns the dashboards). Keep `-XX:NativeMemoryTracking=summary` on a canary permanently, since it cannot be switched on after the fact, and load-test at the peak's concurrency, not its average.

**Follow-ups an interviewer will ask.**
- *Why does the memory fall only after a restart, not after the peak?* Direct buffers are freed when their `DirectByteBuffer` objects are collected and their cleaners run ([09 §7](09-jvm-garbage-collection.md#7-reference-types-cleaner-and-the-end-of-finalization)), which can lag far behind the traffic; and memory returned to the C allocator is often kept by it rather than given back to the kernel ([Q08.04](08-jvm-memory-and-class-loading.md#q08-04)). Resident memory is a high-water mark more often than a live count.
- *Should the memory request equal the limit?* That is a scheduling decision that [49](49-containers-kubernetes-and-aws.md) owns. From the JVM's side, what matters is that the *limit* is the budget the heap and the non-heap limits are sized from, and that the measured peak fits under it with headroom.
- *What if the canary's NMT diff is flat and RSS still grows?* Then the growth is in native code outside the JVM's ledger or in the allocator's retained memory; list the native libraries the service loads, compare `pmap` snapshots for growing anonymous regions, and try glibc trimming (`-XX:TrimNativeHeapInterval`, [Q08.04](08-jvm-memory-and-class-loading.md#q08-04)) as an experiment on the canary.

**Trap to avoid.** Treating 137 as "Java ran out of memory" and raising `-Xmx` or the heap percentage. The heap was the one area that was fine, and every megabyte given to it is taken from the area that grew.

</details>

<a id="q10-28"></a>
### Q10.28 · Concept · What the JVM learns from the container: `Runtime.availableProcessors()`, `maxMemory()`, CPU limits and the pools sized from them
<!-- ledger: core-java-pdf-02-11 -->

An interviewer asks: "What is the `Runtime` class for? What do `availableProcessors()`, `maxMemory()`, `totalMemory()` and `freeMemory()` return inside a container with a CPU limit of 1.5 and a memory limit of 2 GiB, and which parts of the JVM and of your code size themselves from those numbers?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** `Runtime` is the JVM's view of its own process: resource queries (processors and heap memory), shutdown hooks, `exit`/`halt`, `gc()`, and starting processes with `exec`. In a container the JVM reads the cgroup limits at start-up. `availableProcessors()` becomes the CPU quota rounded up, so 1.5 CPUs gives 2. `maxMemory()` is the heap's maximum, a share of the memory limit (25% by default, so about 512 MiB of 2 GiB), never the limit itself. `totalMemory()` is the heap committed right now and `freeMemory()` the unused part of that; none of the three counts memory outside the heap. From the CPU count come the GC's thread counts, the `ForkJoinPool` common pool (CPUs − 1, at least 1), and with it parallel streams and executor-less `CompletableFuture` stages, plus any pool your code sizes from `availableProcessors()`.

**Full explanation.**

*Processors.* With `UseContainerSupport`, on by default on Linux, HotSpot starts from the CPUs the process may run on and, when the cgroup has a CPU quota, divides it by the period and rounds up, never above the CPUs available [Src: HotSpot jdk-25-ga, cgroupUtil_linux.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/os/linux/cgroupUtil_linux.cpp) [Doc: java man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html). So 0.5 and 1 give 1, 1.5 gives 2. `-XX:ActiveProcessorCount=n` overrides it; the lab uses that flag to stand in for a quota, and `availableProcessors()` returned exactly `n` for 1, 2 and 4 [Lab: ContainerErgonomicsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/ContainerErgonomicsTest.java). The count is a whole number, while the quota still decides how much CPU time those threads get per period; the gap is the throttling of [§11](#11-a-troubleshooting-playbook-cpu-spikes-slow-leaks-and-peak-hour-oom).

*The four memory numbers.* The Javadoc describes them loosely, `maxMemory()` as "the maximum amount of memory that the Java virtual machine will attempt to use" and `totalMemory()` as "the total amount of memory currently available for current and future objects" [Src: JDK 25, java.lang.Runtime](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Runtime.java); in HotSpot all three are heap numbers. The lab's child printed them under G1 with `-Xms16m -Xmx64m`, before and after keeping 40 MiB in 256 KB arrays [Lab: Q10OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/outputs/Q10OutputsTest.java):

| Moment | `maxMemory()` | `totalMemory()` | `freeMemory()` |
|---|---|---|---|
| start | 67,108,864 (exactly `-Xmx`) | 18,874,368 (about `-Xms`) | 8,620,440 |
| after keeping 40 MiB | 67,108,864 | 63,963,136 | 4,456,336 |

(One run, 2026-12-15; the test asserts the relations: `max` equals `-Xmx` and never changes, `total` starts at or above `-Xms` and grows toward `max` as the heap is used, `free` is less than `total`.) So `totalMemory() - freeMemory()` is the heap in use, garbage included, and `maxMemory()` is the ceiling the heap may grow to. Two details matter when these numbers feed a dashboard or a sizing rule:

- **`maxMemory()` can be below `-Xmx`.** Under Serial with `-Xmx64m` the lab's child reported 64,880,640 bytes, about 2 MiB less (the test asserts "below `-Xmx`", for Serial); in a manual run Parallel reported 59,768,832. For Serial the source says why: the young generation's maximum is its reserved size minus one survivor space, which never holds new objects at the same time as the other [Src: HotSpot jdk-25-ga, defNewGeneration.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/serial/defNewGeneration.cpp). Compute ratios from the number the JVM reports, and expect it to differ between collectors.
- **None of them is the process's memory.** A JVM with `-Xmx64m` committed about twice that in total, and `maxMemory()` says nothing about Metaspace, thread stacks, code cache or direct buffers [Lab: ContainerErgonomicsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/ContainerErgonomicsTest.java) [Lab: NativeMemoryTrackingTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/NativeMemoryTrackingTest.java). Comparing `maxMemory()` with the container limit is comparing one store with the whole building ([§10](#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)).

*Who sizes from the CPU count.* The GC's parallel and concurrent worker counts ([09 §8](09-jvm-garbage-collection.md#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)), the JIT's compiler threads ([§1](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation)), the common pool with parallelism `availableProcessors() - 1` but at least 1 (in the lab: 1 CPU → 1, 2 → 1, 4 → 3) [Src: JDK 25, java.util.concurrent.ForkJoinPool](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ForkJoinPool.java) [Lab: ContainerErgonomicsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/ContainerErgonomicsTest.java), and therefore parallel streams and every `…Async` stage without an executor; and every `Executors.newFixedThreadPool(Runtime.getRuntime().availableProcessors())` in application code and libraries. The 1.5-CPU pod of the question has a common pool of 1 worker, as a 1-CPU pod does. [§10](#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)'s Production scenario is the batch that slowed down because of it.

*The rest of `Runtime`, in one line each.* `addShutdownHook` registers threads that run on a normal exit and on `SIGTERM`, not after `SIGKILL` and not after `-XX:+ExitOnOutOfMemoryError` [Lab: KillSignalTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s10/KillSignalTest.java) [Src: HotSpot jdk-25-ga, debug.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/utilities/debug.cpp) (graceful shutdown of a Spring service is [21](21-spring-boot-actuator-and-operations.md)'s and [49](49-containers-kubernetes-and-aws.md)'s); `halt` ends the process without running them; `gc()` is a request, as [09 §1](09-jvm-garbage-collection.md#1-reachability-gc-roots-and-what-a-collector-guarantees) shows; and the `exec` overloads that take one command string are deprecated since Java 18 as "error-prone", because the string is split on whitespace only, so use `exec(String[])` or `ProcessBuilder` [Src: JDK 25, java.lang.Runtime](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Runtime.java).

**Code.** The program behind the table:

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m10/outputs/Q10_28.java
    public static void main(String[] args) {
        Runtime runtime = Runtime.getRuntime();
        System.out.println("processors=" + runtime.availableProcessors());
        print("start", runtime);
        for (int i = 0; i < BLOCKS; i++) {
            KEPT.add(new byte[BLOCK]);
        }
        print("kept " + KEPT.size() * BLOCK / (1024 * 1024) + " MiB", runtime);
    }
```

The blocks are 256 KB on purpose: under G1 with 1 MB regions, an array larger than half a region is humongous and takes whole regions ([09 §5](09-jvm-garbage-collection.md#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects)), and a first version of this program that kept 1 MiB arrays failed with `Java heap space` in the 64 MB heap after far less than 64 MB of data (manual run, 2026-12-15).

**Follow-ups an interviewer will ask.**
- *Should a service log these numbers?* Yes, once at start-up: `availableProcessors()`, `maxMemory()`, the common pool's parallelism and the sizes of its own pools. It turns "the batch got slow after the move to Kubernetes" into a one-line diagnosis ([§10](#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking) Production scenario).
- *Is `totalMemory() - freeMemory()` a good leak metric?* No: it includes garbage and moves with every allocation. The post-collection occupancy of the old generation is the leak signal ([Q10.21](#q10-21)).
- *What did a Java 8 JVM before update 191 see in a container?* The host's CPUs and memory, so it sized its heap and its pools for the whole machine; container support arrived in Java 10 and 8u191 ([§10](#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking) Version notes).

**Trap to avoid.** Reading `maxMemory()` as "the memory this JVM will use" and comparing it with the container limit. It is the heap ceiling only; the process needs substantially more ([Q10.27](#q10-27)).

</details>

<a id="q10-29"></a>
### Q10.29 · Production scenario · One pod at 100% CPU: from `top -H` to a thread dump to the method, and the usual causes
<!-- ledger: architect-md-04-01, architect-md-02-15, honeywell-optum-md-01-76 -->

A pricing service runs 8 pods, each with a CPU limit of 1. Since this morning's deploy, one pod at a time sits at 100% of its CPU limit for hours, and its p99 latency goes from 80 ms to 2 s; the other pods are normal, the heap and GC log look healthy, and a restart moves the problem to another pod some hours later. Walk through finding the cause.

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** CPU at the limit means some thread is busy; the first job is to find *which* thread, because its name separates application code, the collector and the JIT compiler. Capture first: `top -H -p <pid>` with two frames (the second covers the interval), three thread dumps five seconds apart, and the flight recording. The busiest thread's id matches `nid=` in the dumps; the same frames in all three dumps, with `cpu=` growing by about the interval each time, is a loop. Here it is an application thread that the deploy changed, spinning on an empty queue instead of blocking: one thread burns the pod's whole quota, and the request threads are throttled behind it. Fix the loop to block (`BlockingQueue.take`); then monitor CPU per pod with throttling, and keep the continuous recording so the next spike can be named from `jfr view hot-methods` without a shell.

**Full explanation.**

*What the symptoms say.* One pod at a time, starting after a deploy, moving after a restart: a code path that some pods enter (a rare input, a background job that runs on one instance, a race) rather than load, which would hit all pods. Healthy heap and GC logs make the collector unlikely. A CPU limit of 1 also explains the latency: once the busy thread has used the quota for the period, the cgroup throttles *every* thread of the process until the next period, request threads included [Doc: Linux kernel, Control Group v2](https://github.com/torvalds/linux/blob/master/Documentation/admin-guide/cgroup-v2.rst). This is the "leaky abstraction under load" of [§11](#11-a-troubleshooting-playbook-cpu-spikes-slow-leaks-and-peak-hour-oom): the symptom (latency) is far from the cause (one thread).

*Hypotheses, ranked for this profile.*

1. **An application thread in a loop**: a busy-wait, a retry without backoff, a loop whose exit condition a change broke.
2. **The collector working instead of the application**: an allocation storm or a live set near the heap size, which makes GC threads busy ([Q09.26](09-jvm-garbage-collection.md#q09-26)). The healthy GC log argues against it.
3. **The JIT compiler**: compiler threads busy after a deploy, or recompiling in a deoptimization loop ([§1](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation), [§2](#2-what-the-jit-does-inlining-devirtualization-intrinsics-and-deoptimization)). It would not last for hours.
4. **Too many threads, each doing a little**: thousands of threads created per task, with CPU spent creating, scheduling and switching ([Q13.11](13-concurrency-executors-and-completablefuture.md#q13-11)). The thread count says it at once.

*The evidence that separates them.*

1. **The busiest thread.** `top -H` lists threads instead of processes; read the second frame of `top -H -b -n 2 -d 5 -p <pid>`, because `%CPU` is measured since the last update ([§11](#11-a-troubleshooting-playbook-cpu-spikes-slow-leaks-and-peak-hour-oom) Code) [Doc: procps-ng top(1) man page](https://gitlab.com/procps-ng/procps/-/blob/master/man/top.1). The name classifies the hypothesis: `GC Thread#…` or `G1 …` is 2, `C2 CompilerThre…` is 3 (the kernel cuts names to 15 characters), an application name is 1, and no single busy thread but a huge count is 4. HotSpot's compiler threads are hidden from `ThreadMXBean` and its GC workers are not Java threads, so only the kernel's view shows them [Lab: HotThreadsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s11/HotThreadsTest.java).
2. **The thread's stack.** The busiest thread's id is its `nid=` in a JDK 25 thread dump (decimal; Java 17 printed it in hex) [Lab: ThreadStatesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s07/ThreadStatesTest.java). In the three dumps it is `RUNNABLE` in the same few frames each time, and its header's `cpu=` grows by about five seconds between dumps five seconds apart: a thread that uses a whole CPU ([§7](#7-thread-dumps-states-deadlocks-and-contention)).
3. **The method.** The frames name it, and the continuous recording confirms it without a shell: `jfr view hot-methods` on a dump of the last minutes ranks the methods by CPU samples [Lab: SamplingProfileTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s06/SamplingProfileTest.java).

In this incident the busiest thread is `price-refresh`, the frames are in the refresher's `run` loop and `ConcurrentLinkedQueue.poll`, and the deploy's diff shows why: a `BlockingQueue.take()` was replaced by a `poll()` in a `while (running)` loop "to make shutdown easier". Whenever the queue is empty, the loop spins. Only the instance that won the refresher's leader election runs it, which is why one pod at a time is hot.

**Code.** The loop as deployed, and the fix, as two methods of the lab class that the test runs on a queue:

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m10/s11/PriceRefreshLoops.java
    // As deployed: spins on a CPU whenever the queue is empty
    public static void spinning(BooleanSupplier running, Queue<PriceUpdate> updates, Consumer<PriceUpdate> apply) {
        while (running.getAsBoolean()) {
            PriceUpdate update = updates.poll(); // ConcurrentLinkedQueue: returns null at once
            if (update != null) {
                apply.accept(update);
            }
        }
    }

    // Fix: block until there is work, with a timeout so the loop can still see `running` change
    public static void parking(BooleanSupplier running, BlockingQueue<PriceUpdate> updates, Consumer<PriceUpdate> apply)
            throws InterruptedException {
        while (running.getAsBoolean()) {
            PriceUpdate update = updates.poll(1, TimeUnit.SECONDS); // a BlockingQueue: parks while empty
            if (update != null) {
                apply.accept(update);
            }
        }
    }
```

The timed `poll` of a `BlockingQueue` waits "up to the specified wait time if necessary for an element to become available" [Src: JDK 25, BlockingQueue.java](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/BlockingQueue.java), so the thread parks, uses no CPU while the queue is empty, and still rechecks `running` once a second; `take()` plus an interrupt on shutdown works too ([12 § 10](12-concurrency-locks-atomics-collections.md#10-blocking-queues-arrayblockingqueue-linkedblockingqueue-synchronousqueue-delayqueue-and-producerconsumer) owns the queues). In the lab, on an empty queue the `poll()` loop uses 200 ms of CPU time within a bounded wait, while the timed-`poll` loop applies an update as soon as it arrives, then parks in `TIMED_WAITING`, uses less than 20 ms of CPU while the test thread spends 200 ms of its own, and ends within its timeout once `running` turns false [Lab: PriceRefreshLoopsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s11/PriceRefreshLoopsTest.java). The lab's version of the finding step: a platform thread burning CPU in a loop ranks first in an in-process `top -H` in each of three repetitions, while waiting threads together use less [Lab: HotThreadsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s11/HotThreadsTest.java).

*During the incident.* After the capture, restarting the hot pod is reasonable: the evidence is saved, and the leader election moves the loop elsewhere, so it buys hours, not a fix. Roll back the deploy if the fix cannot ship quickly.

*Prevention and what to monitor.* CPU per pod next to the cgroup's throttling counters (`nr_throttled`, `throttled_usec` from `cpu.stat`) [Doc: Linux kernel, Control Group v2](https://github.com/torvalds/linux/blob/master/Documentation/admin-guide/cgroup-v2.rst), because the per-minute average of a throttled pod understates its stalls; a continuous flight recording on every instance ([Q10.19](#q10-19)); the capture script in the image ([§11](#11-a-troubleshooting-playbook-cpu-spikes-slow-leaks-and-peak-hour-oom)); and a review rule that background loops block or sleep, never spin. Dashboards are [44](44-observability-logging-metrics-slos.md)'s.

**Follow-ups an interviewer will ask.**
- *What if the top threads were `GC Thread#0` to `#3`?* Then the collector is busy: read the GC log for back-to-back collections and how much each frees, and follow [Q09.26](09-jvm-garbage-collection.md#q09-26) (allocation rate) or [Q10.21](#q10-21) (a live set near the heap). The fix is less allocation or a correctly sized heap, not a faster CPU.
- *The busiest thread is `ForkJoinPool-1-worker-2`. What does that tell you?* Little by itself: with virtual threads, a hot virtual thread's CPU shows on its carrier, a `ForkJoinPool` worker, and the virtual thread itself reports no CPU time; read the carrier's stack, or a JFR CPU profile, which attributes samples to the virtual thread's frames [Lab: HotThreadsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s11/HotThreadsTest.java).
- *Thousands of threads and high CPU: same playbook?* The first evidence is the count and the names in one dump; a pool without a maximum or a thread per task is the usual cause, and the fix is a bounded executor ([Q13.11](13-concurrency-executors-and-completablefuture.md#q13-11)). Each thread also commits stack memory, so the same bug often ends in a memory kill too ([Q10.27](#q10-27)).

**Trap to avoid.** Starting from the process's CPU graph or a profiler's process-wide hot method. The question is "which thread, doing what", and the thread's name answers half of it before any profiler runs.

</details>

<a id="q10-30"></a>
### Q10.30 · Trade-off · p50 is fine and p99 is bad: the order in which to rule out GC, safepoints, locks, pools and downstream calls
<!-- ledger: data-storage-md-01-13, architect-md-04-02, architect-md-04-06, architect-answers-pdf-03-01, architect-md-09-04 -->

An interviewer asks: "A service's median latency is 40 ms and steady, but its p99 has crept from 200 ms to 1.5 s. CPU is moderate. In what order would you rule out the causes, garbage collection, safepoints, lock contention, pool starvation and slow downstream calls, and why that order? What is tail amplification, and how does fan-out make it worse?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** A bad tail with a good median means *some* requests wait for something: a pause that stops every thread for a moment, a queue some requests join, or a dependency that is slow some of the time. Rule out the causes in order of how cheap the evidence is and how definite its answer: GC pauses first (the GC log lines up pauses with slow requests or rules them out), then time to safepoint (the safepoint log, same logs), then lock contention (thread dumps and JFR's contention events), then pool starvation (pool metrics and dumps), then downstream calls (client-side latency per dependency and traces). The trade-off is that the cheapest checks are not the likeliest causes: in a service that calls others, downstream latency is often the answer, so if per-dependency latency is already on a dashboard, look at it in the first minute. Fan-out amplifies the tail: a request that waits for 100 calls, each slow 1% of the time, is slow 63% of the time.

**Full explanation.**

*Why the order.* Each step reads evidence that should already exist, and each one excludes a whole class of causes before the next, more expensive step:

| Step | Evidence | Cost to get | Rules it in when | Rules it out when |
|---|---|---|---|---|
| 1. GC pauses | the GC log's pause lines ([Q09.25](09-jvm-garbage-collection.md#q09-25)) | none: already on disk | pause durations near the p99 excess, at the times of slow requests | pauses are short, or do not line up with slow requests |
| 2. Time to safepoint | `-Xlog:safepoint`, which separates reaching the safepoint from the pause itself ([09 §9](09-jvm-garbage-collection.md#9-safepoints-and-time-to-safepoint)) | none if the policy logs it ([Q10.19](#q10-19)) | long "reaching" times: the application stopped longer than any GC pause ([Q09.28](09-jvm-garbage-collection.md#q09-28)) | stopped times stay small |
| 3. Locks | 3 dumps: many threads `BLOCKED` or parked on one address with an owner; JFR `contention-by-site` [Lab: ContentionEventTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s06/ContentionEventTest.java) | seconds; safepoint operations | the same lock in every dump, with a moving owner | no shared wait across dumps |
| 4. Pools | pool metrics (active = max, queue growing); dumps with every worker in the same wait ([Q10.18](#q10-18)) | free if exported; else the dumps | active equals the maximum when the tail grows | the pools have idle threads at the bad moments |
| 5. Downstream | client latency per dependency, traces; threads `RUNNABLE` in socket reads [Lab: ThreadStatesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s07/ThreadStatesTest.java) | needs per-dependency metrics or tracing | one dependency's p99 tracks yours | every dependency is fast when you are slow |

The first two are JVM-wide stops: every request in flight during a pause gets slower by its length, which hurts the tail and barely moves the median when pauses are rare. That is why a GC problem can show as a tail problem with modest CPU: the pause is short against a one-minute CPU sample, even though GC worker threads are busy during it (the common phrasing "GC spikes latency without high CPU" is precise only as "without high *average* CPU"). Locks, pools and downstream calls delay only the requests that touch them, which is also a tail shape. The order also follows the evidence's reliability: logs give timestamps you can line up with slow requests, while dumps are samples that can miss a short wait.

*The trade-off.* Ordering by cheapness assumes every cause is equally likely, and it is not. Most p99 problems in a service that calls databases and other services are downstream, so the pragmatic order is: glance at per-dependency latency first if it exists (one minute, often decisive), then run the JVM checks 1–4 in order, because they are definite and cheap, and spend time on tracing only if they all come back clean. Without per-dependency metrics, the JVM order is the only fast one, and the dumps of step 3 already show threads `RUNNABLE` in socket reads, which points at step 5 early. A team that jumps straight to "it's GC" and changes collectors skips the check that costs nothing and usually changes the wrong thing (tuning follows the log, not the guess) ([09 §8](09-jvm-garbage-collection.md#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)).

*Tail amplification by fan-out.* If a request calls `n` backends in parallel and needs all the answers, it is as slow as its slowest call. With each call slow with probability `p`, the request is fast only when all `n` are, so the share of slow requests is `1 − (1 − p)^n`. For `p` = 1% and `n` = 100 that is 1 − 0.99¹⁰⁰ ≈ 0.634: about 63% of requests see some backend's p99, which makes the backends' p99 the caller's *median*. Fan-out turns a rare slowness into a common one, which is why a service with wide fan-out needs tighter tails from its dependencies than its own target. The remedies (timeouts, hedged requests sent to a second replica after a delay, partial results) are [42](42-resilience-patterns.md)'s; percentiles and how to aggregate them are [44](44-observability-logging-metrics-slos.md)'s.

*When the dashboard looks normal.* Moderate CPU and a healthy heap are themselves clues: the tail is waiting, not working, so look at what waits. A CPU graph below the limit can still hide throttling at the quota's period ([Q10.29](#q10-29)), and the per-tier method, checking the application, the storage and the network for utilization, saturation and errors, is [54](54-architect-production-scenarios.md)'s.

**Follow-ups an interviewer will ask.**
- *The GC log shows 300 ms pauses, but only every ten minutes. Is GC the cause of a 1.5 s p99?* No: a 300 ms pause cannot add 1.3 s to a request, and one pause in ten minutes touches far less than 1% of requests. It may explain p99.99; something else explains p99.
- *Pauses are short, but the safepoint log shows the application stopped for 800 ms. What now?* A thread took long to reach the safepoint, often a long counted loop or a large array copy; [Q09.28](09-jvm-garbage-collection.md#q09-28) finds the thread and the fix.
- *Why not take a heap dump to investigate the tail?* It answers a memory question, not a latency one, and it stops the application for the whole walk, making the tail you are measuring worse ([§5](#5-the-diagnostic-command-line-tools-jcmd-jstack-jmap-jstat-and-jinfo)).

**Trap to avoid.** Looking at averages, or at one aggregated percentile across all instances. Averages hide the tail, and one slow instance or one slow dependency can own the whole p99; break it down per instance and per dependency before ranking causes.

</details>


## Hands-on exercises

<a id="ex10-1"></a>
### Exercise 10.1 · Benchmark it right

**Problem.** A pull request replaces the boxed stream that sums an order's line amounts with a loop over an `int[]`. Its evidence is one printout: `array loop is 8.4x faster`. The program behind it is the kind [§4](#4-microbenchmarking-with-jmh-and-why-naive-timing-lies) warns about: it builds the inputs, calls each method once between two `System.nanoTime()` reads, and divides.

```java
package dev.interview.jvm.m10.ex1;

import java.util.List;
import java.util.Locale;

// The starting code of Exercise 10.1, kept as it was written: one call of each method, each between two
// System.nanoTime() reads, in the JVM that just started. The ratio it prints is the number the exercise teaches
// not to trust.
public final class NaiveTimer {

    static final int DEFAULT_SIZE = 1_000_000;

    private NaiveTimer() {}

    public static void main(String[] args) {
        int size = args.length > 0 ? Integer.parseInt(args[0]) : DEFAULT_SIZE;
        int[] amounts = Sums.amounts(size);
        List<Integer> boxed = Sums.boxed(amounts);

        long start = System.nanoTime();
        int streamSum = Sums.boxedStream(boxed);
        long streamNanos = System.nanoTime() - start;

        start = System.nanoTime();
        int loopSum = Sums.arrayLoop(amounts);
        long loopNanos = System.nanoTime() - start;

        System.out.println("boxed stream " + streamNanos + " ns, sum " + streamSum);
        System.out.println("array loop " + loopNanos + " ns, sum " + loopSum);
        System.out.printf(Locale.ROOT, "array loop is %.1fx faster%n", (double) streamNanos / loopNanos);
    }
}
```
<sub>Source: [labs/jvm/src/main/java/dev/interview/jvm/m10/ex1/NaiveTimer.java](../labs/jvm/src/main/java/dev/interview/jvm/m10/ex1/NaiveTimer.java)</sub>

Seven runs of it on the lab machine printed ratios from 7.5 to 9.4 (2026-12-15, JDK 25.0.5.1, 4 CPUs; the sums were always 499500000). One of them:

```text
boxed stream 28713632 ns, sum 499500000
array loop 3398769 ns, sum 499500000
array loop is 8.4x faster
```

The reviewer asks for a number they can trust. Write `SumBenchmark`, a JMH benchmark of the same two methods of `Sums`, and explain why the printout's ratio is not the answer.

**Constraints.** JMH 1.37, as in [§4](#4-microbenchmarking-with-jmh-and-why-naive-timing-lies). The benchmark calls the production methods `Sums.boxedStream` and `Sums.arrayLoop` unchanged, never copies of them. It lives in the lab's test sources, because that is where the build runs JMH's annotation processor. It measures two input sizes, 1,000 and 100,000 amounts. The tests may not assert a time, which depends on the machine; they assert what is structural (the shape of the class, which results exist, bytes allocated per operation). A test run of the benchmark must take seconds, not the minutes a real measurement takes, without changing the class.

**Acceptance criteria.**
- [ ] (1) Every `@Benchmark` method returns its result or consumes it in a `Blackhole`: no method is `void` without a `Blackhole` parameter (checked by reflection).
- [ ] (2) The inputs live in a `@State` object, built in a `@Setup` method from a non-final `@Param` size, never in `static` or `final` fields (checked by reflection).
- [ ] (3) The class declares at least one fork and explicit warm-up and measurement iterations (checked on the annotations).
- [ ] (4) A short run through `Runner` with `-prof gc` reports a score for both methods at every size, `gc.alloc.rate.norm` of 0 B/op for the array loop (below one byte, JMH's rounding of zero) and more than one byte per element for the boxed stream.
- [ ] (5) A written answer explains why the naive timer's ratio does not transfer, citing two traps from [§4](#4-microbenchmarking-with-jmh-and-why-naive-timing-lies), each backed by what the lab shows about the naive run.

<details><summary>Hint 1</summary>

Write down, for each line of `NaiveTimer`, what JMH does instead: who builds the inputs and when, who calls the method and how many times, who uses the result, and who decides how long to run. Each answer is an annotation or a parameter: `@State` and `@Setup`, `@Benchmark`, the return value, `@Fork`, `@Warmup`, `@Measurement`. For the two sizes, `@Param` on a field runs the benchmark once per value. Then ask how a test could check those choices without running anything: annotations are visible to reflection at run time.

</details>

<details><summary>Hint 2</summary>

For criterion 5, do not argue from memory; ask the JVM what the naive run executed. Run `NaiveTimer` with `-XX:+PrintCompilation` and look for the two `Sums` methods. How many times is each called? Which compiled versions appear, and which of them can a call that is already running switch to ([§1](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation))? Keep the compilation log apart from the program's own lines: both go to standard output by default, and their lines interleave.

</details>

<details><summary>Worked solution</summary>

**Approach.** Translate each habit of the naive timer into the JMH mechanism that replaces it, then make each translation checkable: three by reflection on the class, one by running JMH with the `gc` profiler, and one by looking at what the naive run really executed.

1. **The inputs.** `NaiveTimer` builds its arrays in `main`. In JMH they become non-final instance fields of a `@State` class, built by a `@Setup` method, which runs outside the measured time (at `Level.Trial` by default, once per fork). The size is a `@Param` field: JMH injects its value "before any `Setup` method is called", and the Javadoc asks for `@Param` fields to be non-final fields of `@State` classes [Src: JMH 1.37, Param.java](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/annotations/Param.java) [Src: JMH 1.37, Setup.java](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/annotations/Setup.java). Non-final instance fields are also what keeps constant folding away [Doc: JMHSample_10_ConstantFold](https://github.com/openjdk/jmh/blob/1.37/jmh-samples/src/main/java/org/openjdk/jmh/samples/JMHSample_10_ConstantFold.java).
2. **The call.** Each `@Benchmark` method makes one call and returns the sum; the generated harness loops, counts and passes every returned value to a `Blackhole` ([§4](#4-microbenchmarking-with-jmh-and-why-naive-timing-lies)). A `@Benchmark` method must be public, and its parameters may only be `@State` objects or JMH classes such as `Blackhole` [Src: JMH 1.37, Benchmark.java](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/annotations/Benchmark.java).
3. **The run shape.** `@Fork(3)`, `@Warmup(iterations = 5, time = 1)` and `@Measurement(iterations = 5, time = 1)` write down what a real measurement uses. Each of the three annotations "may be overridden with the runtime options", so a test passes its own short settings without touching the class [Src: JMH 1.37, Fork.java](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/annotations/Fork.java) [Src: JMH 1.37, Warmup.java](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/annotations/Warmup.java) [Src: JMH 1.37, Measurement.java](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/annotations/Measurement.java). Leaving an attribute out is not the same as choosing JMH's default: the annotations' default values are markers (`BLANK_FORKS` and `BLANK_ITERATIONS` are both `-1`), so a check can tell "declared" from "left to the defaults or the command line" (read from the 1.37 jar with `javap -constants`).
4. **The checks as rules.** `BenchmarkRule` is a Strategy written as an enum: each constant inspects a class by reflection and returns what it found wrong, so a rule that holds returns an empty list and a test reads like the criterion. The rules run against `SumBenchmark` and against `TrapSumBenchmark`, the naive code moved into `@Benchmark` methods with its habits intact (void methods, `static final` inputs, no `@State`, no run shape). That class compiles and JMH generates a harness for it, which is the point of the fixture: nothing in the toolchain stops these traps, so the rules have to, and the trap class proves each rule can fail.
5. **The allocation check.** A test runs JMH through `Runner` with one fork, two warm-up and three measurement iterations of 300 ms and the `gc` profiler, and reads `gc.alloc.rate.norm` for each benchmark and size. Bytes per operation do not depend on the machine's speed, so they can be asserted where a time cannot.
6. **The written answer.** Run the naive timer with `-XX:+PrintCompilation -XX:+DisplayVMOutputToStderr` and the two streams sent to separate files, then compare its timings with JMH's at the same size.

The two methods under test, unchanged by the exercise:

```java
package dev.interview.jvm.m10.ex1;

import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;

// The two ways of summing order-line amounts that Exercise 10.1 compares. Both return the same int for the same
// amounts, so a benchmark of one against the other compares like with like.
public final class Sums {

    private Sums() {}

    // Every partial sum above 127 is boxed into a new Integer: the Integer cache covers only -128 to 127.
    public static int boxedStream(List<Integer> amounts) {
        return amounts.stream().reduce(0, Integer::sum);
    }

    public static int arrayLoop(int[] amounts) {
        int sum = 0;
        for (int amount : amounts) {
            sum += amount;
        }
        return sum;
    }

    // Amounts 0 to 999, repeating: the same values for the array and for the list built from it.
    public static int[] amounts(int size) {
        return IntStream.range(0, size).map(i -> i % 1_000).toArray();
    }

    public static List<Integer> boxed(int[] amounts) {
        return Arrays.stream(amounts).boxed().toList();
    }
}
```
<sub>Source: [labs/jvm/src/main/java/dev/interview/jvm/m10/ex1/Sums.java](../labs/jvm/src/main/java/dev/interview/jvm/m10/ex1/Sums.java)</sub>

The benchmark:

```java
package dev.interview.jvm.m10.ex1;

import java.util.List;
import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;

// Exercise 10.1's solution: NaiveTimer's comparison as a JMH benchmark. The inputs are non-final fields of this
// @State object, built by a Trial-level @Setup from the @Param size, outside the measured time; each method returns
// its sum, which the generated harness consumes in a Blackhole. The annotations set the run shape for a real
// measurement; runtime options (a test's short run, a command line) override them.
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Fork(3)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
public class SumBenchmark {

    @Param({"1000", "100000"})
    private int size;

    private int[] amounts;
    private List<Integer> boxedAmounts;

    @Setup
    public void fill() {
        amounts = Sums.amounts(size);
        boxedAmounts = Sums.boxed(amounts);
    }

    @Benchmark
    public int boxedStream() {
        return Sums.boxedStream(boxedAmounts);
    }

    @Benchmark
    public int arrayLoop() {
        return Sums.arrayLoop(amounts);
    }
}
```
<sub>Source: [labs/jvm/src/test/java/dev/interview/jvm/m10/ex1/SumBenchmark.java](../labs/jvm/src/test/java/dev/interview/jvm/m10/ex1/SumBenchmark.java)</sub>

Two of the three rules (the third, `RUN_SHAPE_IS_DECLARED`, compares the three annotations' values with 1, and the private helpers collect `@Benchmark` methods, `@State` classes and non-synthetic fields; see the file):

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m10/ex1/BenchmarkRule.java
// The three structural rules of Exercise 10.1, read by reflection from a benchmark class (Strategy as an enum: each
// rule inspects the class and names what it found wrong; an empty list means the rule holds). They check what a
// reviewer checks before reading any score; they cannot tell whether the numbers are right.
enum BenchmarkRule {

    // Criterion 1: a result that nobody uses lets the JIT remove the work.
    RESULTS_ARE_CONSUMED {
        @Override
        List<String> violations(Class<?> benchmark) {
            return benchmarkMethods(benchmark)
                    .filter(method -> method.getReturnType() == void.class && !takesBlackhole(method))
                    .map(method -> method.getName() + " returns void and takes no Blackhole")
                    .toList();
        }
    },

    // Criterion 2: inputs the JIT can see as constants let it fold the computation.
    INPUTS_COME_FROM_STATE {
        @Override
        List<String> violations(Class<?> benchmark) {
            Set<Class<?>> states = stateClasses(benchmark);
            List<String> found = new ArrayList<>();
            if (states.isEmpty()) {
                found.add("no @State class holds the inputs");
            }
            if (states.stream().flatMap(BenchmarkRule::fields).noneMatch(BenchmarkRule::isMutableParam)) {
                found.add("no non-final @Param field sets the input size");
            }
            if (states.stream().flatMap(BenchmarkRule::methods).noneMatch(m -> m.isAnnotationPresent(Setup.class))) {
                found.add("no @Setup method builds the inputs");
            }
            Stream.concat(Stream.of(benchmark), states.stream())
                    .distinct()
                    .flatMap(BenchmarkRule::fields)
                    .filter(field -> isInput(field.getType()) && isFinalOrStatic(field))
                    .forEach(field -> found.add(field.getName() + " is a static or final input field"));
            return found;
        }
    },
```

The run with the `gc` profiler:

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m10/ex1/SumBenchmarkTest.java
    @Test
    @DisplayName("Ex10.1 · (4) a short run with -prof gc scores both methods at every size; the array loop allocates"
            + " 0 B/op and the boxed stream more than 1 B per element")
    void gcProfilerRunSeparatesTheTwoSums(@TempDir Path workDir) throws Exception {
        Collection<RunResult> results = new Runner(new OptionsBuilder()
                        .include(Pattern.quote(SumBenchmark.class.getName() + "."))
                        .forks(1)
                        .warmupIterations(2)
                        .warmupTime(SHORT)
                        .measurementIterations(3)
                        .measurementTime(SHORT)
                        .addProfiler("gc")
                        .shouldFailOnError(true)
                        .output(workDir.resolve("jmh.log").toString())
                        .build())
                .run();

        assertThat(results)
                .extracting(SumBenchmarkTest::label)
                .containsExactlyInAnyOrder(
                        "arrayLoop@1000", "arrayLoop@100000", "boxedStream@1000", "boxedStream@100000");
        assertThat(results)
                .allSatisfy(run -> assertThat(run.getPrimaryResult().getScore()).isPositive());
        assertThat(results).allSatisfy(SumBenchmarkTest::assertAllocation);
    }

    // Within JMH's rounding, "0 B/op" is a value below one byte: JMH prints it as ≈ 10⁻³ (§4's manual run).
    private static void assertAllocation(RunResult run) {
        double bytesPerOperation = bytesPerOperation(run);
        if (method(run).equals("arrayLoop")) {
            assertThat(bytesPerOperation).as(label(run)).isLessThan(1.0);
        } else {
            assertThat(bytesPerOperation).as(label(run)).isGreaterThan(size(run));
        }
    }
```

A real measurement uses the class's own annotations (`java -cp <test class path> org.openjdk.jmh.Main 'ex1\.SumBenchmark\.' -prof gc`, 2026-12-15, JDK 25.0.5.1, 4 CPUs, `Blackhole mode: compiler`; the `gc.alloc.rate`, `gc.count` and `gc.time` lines cut). `Cnt` is 15 because 3 forks × 5 measurement iterations were kept:

```text
Benchmark                                    (size)  Mode  Cnt        Score     Error   Units
SumBenchmark.arrayLoop                         1000  avgt   15        0.254 ±   0.003   us/op
SumBenchmark.arrayLoop:gc.alloc.rate.norm      1000  avgt   15        0.002 ±   0.001    B/op
SumBenchmark.arrayLoop                       100000  avgt   15       27.151 ±   0.870   us/op
SumBenchmark.arrayLoop:gc.alloc.rate.norm    100000  avgt   15        0.190 ±   0.006    B/op
SumBenchmark.boxedStream                       1000  avgt   15        3.881 ±   0.333   us/op
SumBenchmark.boxedStream:gc.alloc.rate.norm    1000  avgt   15    15896.027 ±   0.002    B/op
SumBenchmark.boxedStream                     100000  avgt   15      472.091 ±  31.276   us/op
SumBenchmark.boxedStream:gc.alloc.rate.norm  100000  avgt   15  1599899.328 ±   0.220    B/op
```

The loop is about 15 times faster at 1,000 amounts and 17 times at 100,000, and the error bars are far apart at both sizes. The boxed stream allocates about 16 bytes per amount, a new `Integer` for nearly every partial sum ([§4](#4-microbenchmarking-with-jmh-and-why-naive-timing-lies)); in the cut lines, its measurement ran about 150 collections per size and the loop's none. The loop's 0.190 B/op at 100,000 is not an allocation of the loop: the cut `gc.alloc.rate` lines show the same 0.007 MB/s at both sizes, about 7 KB per one-second iteration, which is the harness's own allocation divided by the number of calls; at 27 µs per call there are about a hundred times fewer calls to divide it by than at 0.25 µs.

**How each criterion is met.**
- (1) Both methods return their `int`, which the generated harness consumes. `resultsAreConsumed` asserts that `RESULTS_ARE_CONSUMED` finds nothing in `SumBenchmark` and names both void methods of `TrapSumBenchmark` [Lab: SumBenchmarkTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/ex1/SumBenchmarkTest.java).
- (2) `SumBenchmark` is its own `@State(Scope.Thread)`, with a non-final `@Param` size and a `@Setup` method building two non-final instance fields. `inputsComeFromState` asserts that `INPUTS_COME_FROM_STATE` finds nothing there, and five violations in the trap class: no `@State`, no `@Param`, no `@Setup`, and the two `static final` inputs; `inputsMayComeFromAParameterState` checks that the rule also accepts the alternative below [Lab: SumBenchmarkTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/ex1/SumBenchmarkTest.java).
- (3) `runShapeIsDeclared` asserts that `@Fork`, `@Warmup` and `@Measurement` are present with values of at least 1 on `SumBenchmark` and that all three are reported missing on the trap class [Lab: SumBenchmarkTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/ex1/SumBenchmarkTest.java).
- (4) `gcProfilerRunSeparatesTheTwoSums` asserts exactly four results (two methods × two sizes), a positive score for each, less than one byte per operation for the loop and more bytes per operation than amounts for the stream. It was green in 3 of 3 runs (2026-12-15), so the criterion keeps its full form, not the "both report a value" fallback the plan allows [Lab: SumBenchmarkTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/ex1/SumBenchmarkTest.java).
- (5) The written answer is below; `naiveTimerMeasuresColdCode` asserts the compilation facts it relies on [Lab: NaiveTimerTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/ex1/NaiveTimerTest.java).

**The written answer: why 8.4× does not transfer.** At the naive timer's own size, 1,000,000 amounts, JMH measured the loop at 301 ± 33 µs and the stream at 5,334 ± 577 µs, a ratio of about 17.7 (`-p size=1000000 -f 2`, otherwise the class's annotations, one run, 2026-12-15). The naive timer's calls took about 3.3 ms and 26 to 31 ms: each about 11 and 5 times slower than steady state, by different factors, so the ratio came out at half the real one. Here the naive number understated the gain; with other code it overstates it. Two traps of [§4](#4-microbenchmarking-with-jmh-and-why-naive-timing-lies) explain it:

- **No warm-up.** Each method is timed on its first and only call. Leaving the interpreter for good takes many calls: a method is compiled for normal calls after hundreds of invocations ([§1](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation)), and for a method with something to profile, like these two, the move from tier 3 to tier 4 (C2) counts the invocations made in tier-3 code, which HotSpot 25 keeps separately in the method's profile [Src: HotSpot jdk-25-ga, compilationPolicy.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compilationPolicy.hpp) [Src: HotSpot jdk-25-ga, compilationPolicy.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compilationPolicy.cpp). A single call that started in the interpreter makes none. The test asserts the consequence: in the naive run, no tier-4 compilation of either `Sums` method is a normal one [Lab: NaiveTimerTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/ex1/NaiveTimerTest.java). The code JMH measures, steady-state C2 code entered by ordinary calls, never ran in the naive timer.
- **A long-running call measured as one timing (the "timing loop" trap).** Inside its one call, `arrayLoop` loops a million times, so the JVM replaces the running interpreter frame by on-stack replacement at the loop back-edge ([§1](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation)). In 3 of 3 manual runs, `-XX:+PrintCompilation` showed three compilations of `arrayLoop`, all triggered by that one call (it is the only one): a tier-3 OSR version, a tier-3 version for normal calls and a tier-4 OSR version, after which the tier-3 OSR code was retired with `made not entrant: OSR invalidation of lower level`. The normal-call version is compiled because HotSpot raises a method's normal level to its OSR level "to avoid OSRs during each invocation" [Src: HotSpot jdk-25-ga, compilationPolicy.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/compilationPolicy.cpp), but the running call cannot switch to it, and no later call ever comes. The 3.3 ms is a blend of interpreter code, whichever OSR versions were installed in time, and compilation running at the same time, in proportions that depend on the machine and the compile queue. The stream's single call blends its own mix, through the stream library's code, so the two blends have nothing in common to divide out.

A third trap sharpens the second: the boxed stream allocates about 16 MB in its one call (JMH measured 15,999,933 B/op at 1,000,000 amounts, `-prof gc`, one fork, 2026-12-15), so a collection may land inside its timing, and none can be caused by the loop, which allocates nothing.

**Alternative approach:** keep the inputs in a separate `@State` class (for example a `public static class Amounts` with `Scope.Benchmark`) that each `@Benchmark` method receives as a parameter, and leave `SumBenchmark` itself without state. This is how one fixture is shared between several benchmark classes, or one state is shared by all threads in a multi-threaded run. `SharedStateSumBenchmark` in the lab is this version, and all three rules accept it, because `INPUTS_COME_FROM_STATE` collects the `@State` types the methods receive as well as the class itself (`inputsMayComeFromAParameterState`) [Lab: SumBenchmarkTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/ex1/SumBenchmarkTest.java). **Trade-offs:** a separate state class adds a type and a parameter to each method for no gain in this exercise, where one class measures two methods over the same inputs; it pays off once several benchmark classes need the same fixture. Running the benchmark from a separate Maven project built from `jmh-java-benchmark-archetype`, as the JMH README recommends ([§4](#4-microbenchmarking-with-jmh-and-why-naive-timing-lies)), gives more reliable numbers than a test run; the test run here asserts structure and allocation only, so it needs no such isolation.

**Interviewer follow-ups.**
- *"The loop is 17 times faster. Will the endpoint be 17 times faster?"* No. The benchmark measures one operation in isolation; the endpoint's gain is that operation's share of the request's time, which only a profile of the real service shows ([§6](#6-profiling-with-jdk-flight-recorder-and-mission-control)), and a load test then measures the result ([Q10.11](#q10-11)). The allocation change is the part more likely to matter under load: 16 bytes per amount less garbage means fewer young collections across every request that sums.
- *"A colleague adds `@Fork(0)` so the benchmark runs faster in the IDE. What do you say?"* `0` means "no fork" [Src: JMH 1.37, Fork.java](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/annotations/Fork.java): both benchmarks then run in the IDE's JVM, one after the other, and their profiles mix ([§4](#4-microbenchmarking-with-jmh-and-why-naive-timing-lies), [JMHSample_12_Forking](https://github.com/openjdk/jmh/blob/1.37/jmh-samples/src/main/java/org/openjdk/jmh/samples/JMHSample_12_Forking.java)). `RUN_SHAPE_IS_DECLARED` rejects the class, since it requires at least one fork; for a quick look, override the forks on the command line and leave the class's shape for the real run.
- *"Why do the tests not assert that the loop is faster?"* Because a time depends on the machine, the load on it and the JVM's compile decisions, and a timing assertion is either loose enough to be useless or tight enough to fail on a busy CI runner. Bytes per operation are a property of the code, measured the same on any machine with this JDK, so the test asserts those, and the speed-up is reported by a person from a real run with its errors ([§4](#4-microbenchmarking-with-jmh-and-why-naive-timing-lies)).
- *"How would you keep this benchmark useful after the merge?"* Run it on one dedicated machine on a schedule, store `-rf json` results with the `# VM version` and `# Blackhole mode` lines, and review the trend rather than gate builds on a threshold ([§4](#4-microbenchmarking-with-jmh-and-why-naive-timing-lies), failure modes).

**Tests:** [SumBenchmarkTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/ex1/SumBenchmarkTest.java) (criteria 1 to 4; fixtures [TrapSumBenchmark](../labs/jvm/src/test/java/dev/interview/jvm/m10/ex1/TrapSumBenchmark.java) and [SharedStateSumBenchmark](../labs/jvm/src/test/java/dev/interview/jvm/m10/ex1/SharedStateSumBenchmark.java)) and [NaiveTimerTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/ex1/NaiveTimerTest.java) (criterion 5).

</details>

<a id="ex10-2"></a>
### Exercise 10.2 · A thread-dump analyser

**Problem.** The orders service stops answering at peak hour. CPU is low, the health check is green, and the on-call engineer did what [§7](#7-thread-dumps-states-deadlocks-and-contention) recommends: three `jcmd <pid> Thread.print -l` dumps, a few seconds apart, saved before the restart. Each dump is a few hundred lines per few dozen threads, and the `grep | sort | uniq -c` recipe of [§7](#7-thread-dumps-states-deadlocks-and-contention)'s Code finds the busiest lock address but not its owner, not a cycle, and not what changed between the three files. Write `ThreadDumpReport`, a parser and analyser for JDK 25 dumps, so that the next incident starts from a report instead of a text editor.

```java
// Partial: the public API the exercise asks for; each method is one acceptance criterion
public static ThreadDumpReport parse(Stream<String> lines)          // (1)
public List<ThreadEntry> threads()                                    // (1) name, Java id, nid, cpu=, state, frames, locks
public int unknownLines()                                             // (1)
public Map<Thread.State, List<String>> byState()                      // (2)
public List<Contention> contention()                                  // (3) lock, owner (may be empty), waiters
public List<Set<String>> deadlocks()                                  // (4) from the wait-for graph
public List<Set<String>> reportedDeadlocks()                          // (4) what the JVM printed, for comparison
public List<HotStack> hotStacks(int depth, int limit)                 // (5)
public static List<StuckThread> stuck(List<ThreadDumpReport> dumps)   // (6) dumps oldest first
```

**Constraints.** The input is the text of `jcmd <pid> Thread.print -l` or `jstack -l <pid>` from JDK 25, as [§7](#7-thread-dumps-states-deadlocks-and-contention) describes it; no third-party parser. A line the parser does not recognise is counted and skipped, never an exception: a dump from another JDK build must still produce a report. Deadlocks are computed from the parsed locks, not copied from the dump's "Found one Java-level deadlock" section; that section is parsed only to compare. The tests run on real dumps of child JVMs (route R6 of the lab), plus small text fixtures for the cases a real dump does not produce on demand; no test asserts an address, a thread count of the JVM's own threads or a time. The code follows the lab's rules: small methods, no long `if`/`switch` chains, a named pattern where one replaces branching.

**Acceptance criteria.**
- [ ] (1) Every platform thread of a dump is reported with its name, `nid` and top frame, and every Java thread with its state; an unknown line is counted, never fatal; `jstack -l` output and a JDK 17 header (hexadecimal `nid`) are read too.
- [ ] (2) Java threads are grouped by `Thread.State`, with counts that add up to the number of Java threads.
- [ ] (3) For each monitor or ownable synchronizer with blocked threads: its owner (empty when the dump names none) and its waiters, ranked by the number of waiters. A thread inside `Object.wait()` does not count as the owner of the monitor it waits on.
- [ ] (4) Deadlock cycles found from the wait-for graph (thread → lock it is blocked on → owner) agree with the dump's own report on a real monitor deadlock and a real `ReentrantLock` deadlock, find nothing in a service without a cycle, and leave out a thread that only queues behind a cycle.
- [ ] (5) The top frames shared by the most `RUNNABLE` threads come first (a hot-spot hint); threads in other states are not counted.
- [ ] (6) Given dumps taken seconds apart, the threads in the same state and top method in all of them ("stuck") are reported with the CPU time each used in between; a thread that moved, or is missing from one dump, is not; fewer than two dumps is an error.

<details><summary>Hint 1</summary>

Look at one real entry ([§7](#7-thread-dumps-states-deadlocks-and-contention), "Anatomy of one entry") and classify each line by how it starts: a quote and ` nid=` (a thread header), three spaces and `java.lang.Thread.State:`, a tab and `at`, a tab and `- ` (a lock line), a tab and `- <0x` under `Locked ownable synchronizers:`. Each class becomes one regular expression and one action, and the parser is a loop over a table of them, not a chain of `if`s. Then notice that the dump has sections: after `Found one Java-level deadlock:` the same shapes mean something else (thread names followed by a colon, and stacks that repeat threads you have already read), so the table depends on the section.

</details>

<details><summary>Hint 2</summary>

Ownership is the hard part. A `- locked <a>` line further down a stack means the frame entered the monitor, but if the top of the same stack says `- waiting on <a>` or `- waiting to re-lock in wait() <a>`, the thread released it in `Object.wait()` ([§7](#7-thread-dumps-states-deadlocks-and-contention), "The lock lines"). And a `ReentrantLock` has an owner in the dump only under `Locked ownable synchronizers:`, which `-l` prints. Once every lock address maps to at most one owner, notice that each thread is blocked on at most one lock: following "blocked on → owner" from any thread is a single path, so finding a cycle needs no general graph algorithm.

</details>

<details><summary>Worked solution</summary>

**Approach.** Read the text once into plain records, then answer each question from the records: the parser knows the dump format, and nothing after it does.

1. **Records.** A `ThreadEntry` holds a thread's name, its Java id (`#30`, absent for the JVM's own threads such as `VM Thread`), its `nid`, its `cpu=` value, its state, its frames and two lock facts: the locks it holds and the lock it is blocked on. A `Frame` splits `at dev.x.Cache.read(Cache.java:42)` into the method and the location, because comparisons across threads and dumps use the method: a thread looping inside one method is stopped at a different line each time.
2. **A rule table per section.** `DumpParser` is a Strategy table: for each section of the dump (the threads, the deadlock summary, the deadlock stacks) an ordered list of rules, each a pattern that must match the whole line and an action. The first matching rule applies; a line no rule accepts increments `unknownLines`. A header starts a new entry; `Found one Java-level deadlock:` closes the last entry and switches to the summary section, where `"name":` lines are collected as one reported cycle; `Java stack information for the threads listed above:` switches to a section whose lines are recognised and ignored. The patterns come from what HotSpot 25 prints: the header ([§7](#7-thread-dumps-states-deadlocks-and-contention)), the lock-line wordings in `vframe.cpp`, and the extra lines `javaThread.cpp` prints for some threads, `Carrying virtual thread #<id>` in place of the state line on a carrier thread and `Compiling: …` or `No compile task` on a compiler thread [Src: HotSpot jdk-25-ga, vframe.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/vframe.cpp) [Src: HotSpot jdk-25-ga, javaThread.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/javaThread.cpp). A JDK 17 header has no `[os id]` after the Java id and prints `nid` in hexadecimal [Src: HotSpot jdk-17-ga, thread.cpp](https://github.com/openjdk/jdk/blob/jdk-17-ga/src/hotspot/share/runtime/thread.cpp) [Src: HotSpot jdk-17-ga, osThread.cpp](https://github.com/openjdk/jdk/blob/jdk-17-ga/src/hotspot/share/runtime/osThread.cpp); the header pattern makes the id optional and the `nid` decimal or `0x` hexadecimal.
3. **Lock lines into lock facts.** `- locked` adds a held monitor; `- waiting to lock` and `- parking to wait for` set the lock the thread is blocked on; `- waiting on` (inside `wait()`, waiting for a notification, not for a lock) marks the monitor as released; `- waiting to re-lock in wait()` marks it released *and* blocked on, since HotSpot prints that wording only for a thread whose state is `BLOCKED` on monitor entry [Src: HotSpot jdk-25-ga, vframe.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/vframe.cpp). Each wording maps to one method in a `Map`, not a `switch`. When the entry is built, the held locks are the `locked` monitors minus the released ones, plus the ownable synchronizers.
4. **The wait-for graph.** `WaitForGraph` maps each lock address to its owner. Contention groups the blocked threads by lock and sorts by the number of waiters. For deadlocks, each thread has at most one outgoing edge (blocked on one lock, which has at most one owner), so the walk from a thread is a path that ends, reaches a thread an earlier walk already settled, or meets itself; only the last is a new cycle, and only the threads from the meeting point on are in it.
5. **Hot stacks.** Group the `RUNNABLE` threads that have frames by the methods of their top `depth` frames and rank the groups by size.
6. **Stuck threads.** Match threads across dumps by Java id, which `Thread.threadId()`'s Javadoc calls "unique" and unchanged "during its lifetime" [Doc: Java 25 API, Thread.threadId()](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Thread.html#threadId()); names are not enough, because a pool can replace a dead thread with a new one of the same name. A thread of the last dump is stuck when every dump has it, in the same state, with the same top method. Report the growth of its `cpu=` between the first and the last dump, which [§7](#7-thread-dumps-states-deadlocks-and-contention) names as the field that separates waiting from looping.

The parser's rule tables and its loop:

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m10/ex2/DumpParser.java
    private static final List<Rule> ANYWHERE = List.of(
            Rule.of("Found one Java-level deadlock:", DumpParser::startCycle), Rule.known("\\s*"), Rule.known("=+"));

    private static final Map<Section, List<Rule>> RULES = Map.of(
            Section.THREADS,
            List.of(
                    Rule.of("\"(.*)\" (?:#(\\d+) )?.*?\\bnid=(0x[0-9a-f]+|\\d+)\\b.*", DumpParser::startThread),
                    Rule.of(" +java\\.lang\\.Thread\\.State: ([A-Z_]+)(?: \\(.*\\))?", DumpParser::state),
                    Rule.of("\tat (.+)", DumpParser::frame),
                    Rule.of(
                            "\t- (locked|waiting to lock|waiting on|waiting to re-lock in wait\\(\\)|parking to wait for)"
                                    + " +<(0x[0-9a-f]+)> \\(a (.+)\\)",
                            DumpParser::lockLine),
                    Rule.of("\t- <(0x[0-9a-f]+)> \\(a (.+)\\)", DumpParser::ownedSynchronizer),
                    Rule.known("\t- None"),
                    Rule.known("\t- eliminated .+"),
                    Rule.known("\t- waiting on the Class initialization monitor for .+"),
                    Rule.known("\t- .+ <no object reference available>"),
                    Rule.known(" +Locked ownable synchronizers:"),
                    Rule.known(" +Carrying virtual thread #\\d+"), // a carrier: no state line
                    Rule.known(" +(?:Compiling: .+|No compile task)"), // compiler threads
                    Rule.known("\\d+:"), // jcmd: the target's pid
                    Rule.known("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}"), // jstack: the time of the dump
                    Rule.known("Full thread dump .+"),
                    Rule.known(" +JDK version: .+"),
                    Rule.known("Threads class SMR info:"),
                    Rule.known("_\\w+=.*"),
                    Rule.known("(?:0x[0-9a-f]+,? ?)+"),
                    Rule.known("\\}"),
                    Rule.known("JNI global refs: .+")),
            Section.DEADLOCK_SUMMARY,
            List.of(
                    Rule.of("\"(.+)\":", DumpParser::cycleMember),
                    Rule.known("  \\S.*"), // "waiting to lock monitor ...", "which is held by ..."
                    Rule.of("Java stack information for the threads listed above:", DumpParser::startCycleStacks)),
            Section.DEADLOCK_STACKS,
            List.of(
                    Rule.known("\".+\":"),
                    Rule.known("\tat .+"),
                    Rule.known("\t- .+"),
                    Rule.known("Found \\S+ deadlocks?\\.")));

    // What each lock-line wording means for the thread: one map entry per wording instead of a switch.
    private static final Map<String, BiConsumer<EntryBuilder, LockRef>> LOCK_LINES = Map.of(
            "locked", EntryBuilder::locked,
            "waiting to lock", EntryBuilder::blockedOn,
            "waiting on", EntryBuilder::releasedInWait,
            "waiting to re-lock in wait()", EntryBuilder::relocking,
            "parking to wait for", EntryBuilder::blockedOn);

    private void accept(String line) {
        boolean applied = Stream.concat(ANYWHERE.stream(), RULES.get(section).stream())
                .map(rule -> apply(rule, line))
                .filter(Optional::isPresent)
                .findFirst()
                .map(Optional::get)
                .orElse(false);
        if (!applied) {
            unknownLines++;
        }
    }

    // Empty when the pattern does not match; otherwise whether the action could use the line.
    private Optional<Boolean> apply(Rule rule, String line) {
        Matcher match = rule.pattern().matcher(line);
        return match.matches() ? Optional.of(rule.action().test(this, match)) : Optional.empty();
    }
```

The graph, whole, because it answers criteria 3 and 4:

```java
package dev.interview.jvm.m10.ex2;

import static java.util.Comparator.comparing;
import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.mapping;
import static java.util.stream.Collectors.toCollection;
import static java.util.stream.Collectors.toList;

import dev.interview.jvm.m10.ex2.ThreadDumpReport.Contention;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

// The "waits for a lock held by" relation of one dump: thread -> the lock it is blocked on -> the thread that holds
// that lock. Contention reads the relation per lock; deadlocks are its cycles. A lock nobody is shown to hold (a
// Semaphore, a latch, a ReentrantLock in a dump taken without -l) ends a path: the dump cannot say who would release
// it.
final class WaitForGraph {

    private final List<ThreadEntry> threads;
    private final Map<String, ThreadEntry> ownerByAddress = new HashMap<>();

    WaitForGraph(List<ThreadEntry> threads) {
        this.threads = threads;
        threads.forEach(thread -> thread.held().forEach(lock -> ownerByAddress.putIfAbsent(lock.address(), thread)));
    }

    // Every lock at least one thread is blocked on, the most waited-for first (ties in dump order).
    List<Contention> contention() {
        Map<LockRef, List<String>> waiters = threads.stream()
                .filter(thread -> thread.blockedOn().isPresent())
                .collect(groupingBy(
                        thread -> thread.blockedOn().orElseThrow(),
                        LinkedHashMap::new,
                        mapping(ThreadEntry::name, toList())));
        return waiters.entrySet().stream()
                .map(entry -> new Contention(entry.getKey(), ownerName(entry.getKey()), entry.getValue()))
                .sorted(comparing(
                                (Contention contention) -> contention.waiters().size())
                        .reversed())
                .toList();
    }

    // Each cycle once, as the sorted names of its threads. Threads that wait for a deadlocked thread without being
    // part of the cycle are not in it.
    List<Set<String>> deadlocks() {
        Set<ThreadEntry> settled = Collections.newSetFromMap(new IdentityHashMap<>());
        List<Set<String>> cycles = new ArrayList<>();
        threads.forEach(start -> cycleFrom(start, settled).ifPresent(cycles::add));
        return cycles;
    }

    // Each thread waits for at most one lock, so the walk from a thread is a single path: it ends at a thread that
    // waits for nothing or for a lock without a known owner, reaches a thread an earlier walk settled, or runs into
    // itself, and only the last case is a new cycle.
    private Optional<Set<String>> cycleFrom(ThreadEntry start, Set<ThreadEntry> settled) {
        Map<ThreadEntry, Integer> position = new IdentityHashMap<>();
        List<ThreadEntry> path = new ArrayList<>();
        ThreadEntry current = start;
        while (current != null && !settled.contains(current) && !position.containsKey(current)) {
            position.put(current, path.size());
            path.add(current);
            current = next(current);
        }
        settled.addAll(path);
        if (current == null || !position.containsKey(current)) {
            return Optional.empty();
        }
        return Optional.of(path.subList(position.get(current), path.size()).stream()
                .map(ThreadEntry::name)
                .collect(toCollection(TreeSet::new)));
    }

    private ThreadEntry next(ThreadEntry thread) {
        return thread.blockedOn()
                .map(lock -> ownerByAddress.get(lock.address()))
                .orElse(null);
    }

    private Optional<String> ownerName(LockRef lock) {
        return Optional.ofNullable(ownerByAddress.get(lock.address())).map(ThreadEntry::name);
    }
}
```
<sub>Source: [labs/jvm/src/main/java/dev/interview/jvm/m10/ex2/WaitForGraph.java](../labs/jvm/src/main/java/dev/interview/jvm/m10/ex2/WaitForGraph.java)</sub>

The result records, the hot stacks and the comparison of dumps:

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m10/ex2/ThreadDumpReport.java
    // A lock and the threads blocked on it; owner is empty when the dump names no holder (a Semaphore, a latch).
    public record Contention(LockRef lock, Optional<String> owner, List<String> waiters) {}

    // The top frames (methods only) that several RUNNABLE threads share, and those threads.
    public record HotStack(List<String> methods, List<String> threads) {}

    // A thread found in the same state and top method in every dump; cpuGrowthMillis is the CPU time it used between
    // the first dump and the last (flat: waiting; growing: looping).
    public record StuckThread(String name, Thread.State state, String method, OptionalDouble cpuGrowthMillis) {}

    // (5) Groups RUNNABLE threads by their top `depth` methods and ranks the groups by size (ties in dump order).
    public List<HotStack> hotStacks(int depth, int limit) {
        Map<List<String>, List<String>> byPrefix = threads.stream()
                .filter(thread -> thread.state().equals(Optional.of(Thread.State.RUNNABLE)))
                .filter(thread -> !thread.frames().isEmpty())
                .collect(groupingBy(
                        thread -> topMethods(thread, depth), LinkedHashMap::new, mapping(ThreadEntry::name, toList())));
        return byPrefix.entrySet().stream()
                .map(entry -> new HotStack(entry.getKey(), entry.getValue()))
                .sorted(comparing((HotStack hot) -> hot.threads().size()).reversed())
                .limit(limit)
                .toList();
    }
```

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m10/ex2/StuckThreads.java
    static List<StuckThread> find(List<ThreadDumpReport> dumps) {
        if (dumps.size() < 2) {
            throw new IllegalArgumentException("comparing needs at least two dumps, got " + dumps.size());
        }
        List<Map<Long, ThreadEntry>> byId =
                dumps.stream().map(StuckThreads::index).toList();
        return byId.getLast().values().stream()
                .filter(last -> last.topFrame().isPresent())
                .filter(last -> byId.stream().allMatch(dump -> samePlace(dump.get(id(last)), last)))
                .map(last -> stuck(byId.getFirst().get(id(last)), last))
                .toList();
    }

    private static Map<Long, ThreadEntry> index(ThreadDumpReport dump) {
        return dump.threads().stream()
                .filter(ThreadEntry::isJavaThread)
                .collect(toMap(StuckThreads::id, identity(), (first, second) -> first, LinkedHashMap::new));
    }

    private static boolean samePlace(ThreadEntry earlier, ThreadEntry last) {
        return earlier != null
                && earlier.state().equals(last.state())
                && Objects.equals(
                        earlier.topFrame().map(Frame::method), last.topFrame().map(Frame::method));
    }
```

A manual run of the analyser on the lab's dumps (2026-12-15, JDK 25.0.5.1; a scratch program printing the report's methods, run once) shows what an on-call engineer would read. On one `Thread.print -l` dump of §7's `BusyService`, 33 threads (26 Java threads), 0 unknown lines:

```text
RUNNABLE 10 [Reference Handler, Signal Dispatcher, Service Thread, Monitor Deflation Thread, C2 CompilerThread0, C1 CompilerThread0, Notification Thread, request-0, VirtualThread-unblocker, Attach Listener]
BLOCKED 4 [cache-reader-1, cache-reader-2, cache-reader-3, notified-waiter]
WAITING 6 [Finalizer, request-1, request-2, request-3, request-4, request-5]
TIMED_WAITING 6 [main, Common-Cleaner, cache-owner, notifier, ForkJoinPool-1-worker-1, ForkJoinPool-1-delayScheduler]
5 waiting for java.util.concurrent.Semaphore$NonfairSync owner=(none) [request-1, request-2, request-3, request-4, request-5]
3 waiting for dev.interview.jvm.m10.s07.BusyService$PriceCache owner=cache-owner [cache-reader-1, cache-reader-2, cache-reader-3]
1 waiting for java.lang.Object owner=notifier [notified-waiter]
1 waiting for java.util.concurrent.ForkJoinPool owner=(none) [ForkJoinPool-1-worker-1]
deadlocks=[] reported=[]
```

The top line is the starved pool, and its empty owner is the finding: nothing in the dump names the thread that holds the permit (`request-0`, `RUNNABLE` in a socket read), exactly as [§7](#7-thread-dumps-states-deadlocks-and-contention) warns; the report narrows the search to "who acquires this `Semaphore` and does not release it", which only the code answers. The `notified-waiter` line shows criterion 3's rule at work: that thread's stack has a `- locked` line for the same object, and the report still names `notifier` as the owner. On three dumps of `HotLoopService` one second apart, the stuck list held eight threads: the three `pricing-N` threads in `HotLoopService$PriceLoop.spin` with 2,425 to 2,474 ms of CPU time each between the first and the last dump, and five with a growth of 0.0 ms: `settlement` parked on its latch, and `main`, `Reference Handler`, `Finalizer` and `Common-Cleaner`, which are idle by design. "Stuck" is a filter, not a verdict: the CPU growth separates the loop from the wait, and the names separate the service's threads from the JVM's.

**How each criterion is met.**
- (1) `readsEveryThreadOfARealDump` counts the header lines of a real `BusyService` dump (a quote and ` nid=`) and asserts as many entries, zero unknown lines, `cache-reader-1` as `BLOCKED` with the `nid` equal to the OS id in its header's brackets and `BusyService.readCache` as its top method, and `VM Thread` as a thread without Java id or state. `readsAJstackDump` parses `jstack -l` output of the same JVM with zero unknown lines and checks five of the service's threads equal, field by field except `cpu=`, to the `jcmd` result. The fixtures `countsUnknownLines` (one foreign line between two frames: counted once, both threads and both frames still read) and `readsAHexadecimalNid` (`nid=0x1a2b` read as 6,699) cover what a JDK 25 dump never contains [Lab: ThreadDumpReportTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/ex2/ThreadDumpReportTest.java) [Lab: ThreadDumpFixturesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/ex2/ThreadDumpFixturesTest.java).
- (2) `groupsThreadsByState` asserts exactly the four `BLOCKED` threads, the five pool waiters among the `WAITING` ones, `request-0` among the `RUNNABLE` ones, and that the group sizes add up to the number of Java threads [Lab: ThreadDumpReportTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/ex2/ThreadDumpReportTest.java).
- (3) `ranksContention` asserts the order above (pool first with no owner, then the cache monitor owned by `cache-owner`), `notifier` as the owner of the object `notified-waiter` waits for, and a descending ranking; `namesReentrantLockOwners` asserts that in a `-l` dump of the `ReentrantLock` deadlock each lock's waiter and owner are the two ledger threads crosswise [Lab: ThreadDumpReportTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/ex2/ThreadDumpReportTest.java).
- (4) `findsTheMonitorDeadlock` and `findsTheReentrantLockDeadlockOnlyWithOwners` assert that the graph's cycles equal the JVM's on both real deadlocks; the second also parses a dump of the same JVM taken without `-l`, where the JVM still reports the cycle and the graph finds none, because the text no longer names who holds each `ReentrantLock`. `reportsNoDeadlockWithoutACycle` asserts no cycle either way on `BusyService`. The fixture `findsALongerCycleAndLeavesTheQueueOut` builds a three-thread cycle with a fourth thread queued on one of its locks and no JVM section: the graph reports the three, and the queued thread appears only as a second waiter in the contention list [Lab: ThreadDumpReportTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/ex2/ThreadDumpReportTest.java) [Lab: ThreadDumpFixturesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/ex2/ThreadDumpFixturesTest.java).
- (5) `ranksHotStacks` asserts that the first group of a `HotLoopService` dump starts at `PriceLoop.spin` and holds exactly the three `pricing-N` threads, and that `settlement`, which is `WAITING`, is in no group [Lab: ThreadDumpReportTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/ex2/ThreadDumpReportTest.java).
- (6) `findsStuckThreadsAcrossDumps` takes three dumps half a second apart and asserts the three spinning threads as stuck, `RUNNABLE`, in `PriceLoop.spin`, with positive CPU growth, and `settlement` as stuck and `WAITING` with less CPU growth than any spinning thread: an invariant, not a number. The fixture `leavesMovingAndMissingThreadsOut` asserts that a thread whose top method changed and a thread absent from the first dump are not reported, and that one dump is rejected [Lab: ThreadDumpReportTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/ex2/ThreadDumpReportTest.java) [Lab: ThreadDumpFixturesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/ex2/ThreadDumpFixturesTest.java).

All 14 tests were green in 3 of 3 runs (2026-12-15), including the two that depend on scheduling (criteria 5 and 6), so no criterion needed a weaker fallback.

**Alternative approach:** parse the JSON dump of `jcmd <pid> Thread.dump_to_file -format=json <file>` instead of the text. It has a published schema, so the parser cannot be broken by a change in wording; it lists virtual threads, which `Thread.print` does not; and in Java 25 it carries lock information (`blockedOn`, `waitingOn`, `parkBlocker`, `monitorsOwned`) [Doc: Java 25 API, HotSpotDiagnosticMXBean](https://docs.oracle.com/en/java/javase/25/docs/api/jdk.management/com/sun/management/HotSpotDiagnosticMXBean.html) [Doc: JDK 25 release notes, JDK-8356870](https://www.oracle.com/java/technologies/javase/25-relnote-issues.html). Inside the service, `ThreadMXBean.dumpAllThreads(true, true)` returns the same facts as `ThreadInfo` objects (lock name, lock owner, locked monitors and synchronizers) with no text at all [Doc: Java 25 API, ThreadMXBean](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/ThreadMXBean.html). **Trade-offs:** the JSON dump has no deadlock report to compare with, and it is not what most runbooks, support tickets and `kill -3` logs contain; incidents hand you text, often from a JVM you cannot attach to any more. `ThreadMXBean` works only from inside the process, which is the right place for a watchdog ([§7](#7-thread-dumps-states-deadlocks-and-contention)'s `DeadlockDetector`) and the wrong place for analysing a dump someone attached to a ticket. The text parser is the one that works on any dump you are given, at the price of depending on HotSpot's wording, which is why unknown lines are counted rather than fatal: a rising count is the signal to update the rules.

**Interviewer follow-ups.**
- *"Your report says the pool's lock has no owner. How do you find the culprit?"* From the code, not the dump: list where the pool's `Semaphore` (or connection pool) is acquired and released, then look in the dump for threads inside the code between the two, usually `RUNNABLE` in a socket read or `WAITING` on something else. `request-0` here is such a thread. [Q10.18](#q10-18) ranks this as its first hypothesis, a starved connection pool whose holders' frames name the slow call: fix the dependency or its timeout first, because a bigger pool only moves the queue downstream.
- *"Would this find a deadlock between two services, or two database transactions?"* No. Each Java thread involved is `RUNNABLE` in a socket read, blocked on nothing the dump knows, so the graph has no edge ([§7](#7-thread-dumps-states-deadlocks-and-contention), "What the detector cannot see"). The evidence is on the other side: the database's lock views, or a trace that shows each call waiting on the other.
- *"The service runs on virtual threads. What changes?"* `Thread.print` lists platform threads only, so the waiting requests are missing from the text; use `Thread.dump_to_file -format=json` and parse the JSON (the alternative above), and expect no deadlock report there ([§7](#7-thread-dumps-states-deadlocks-and-contention), "Virtual threads"; module [14](14-concurrency-virtual-threads.md)).
- *"Can it run automatically when latency alerts fire?"* Yes, with limits: three dumps a few seconds apart, analysed off the host, with the report attached to the alert. Each dump is a safepoint pause whose cost grows with the thread count ([§7](#7-thread-dumps-states-deadlocks-and-contention), failure modes), so the trigger fires once per incident, not on a timer, and the dumps are treated as internal data because they name every class on every stack.

**Tests:** [ThreadDumpReportTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/ex2/ThreadDumpReportTest.java) (real dumps; child mains §7's [BusyService](../labs/jvm/src/test/java/dev/interview/jvm/m10/s07/BusyService.java) and [DeadlockedService](../labs/jvm/src/test/java/dev/interview/jvm/m10/s07/DeadlockedService.java), and [HotLoopService](../labs/jvm/src/test/java/dev/interview/jvm/m10/ex2/HotLoopService.java)) and [ThreadDumpFixturesTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/ex2/ThreadDumpFixturesTest.java) (edge cases).

</details>

<a id="ex10-3"></a>
### Exercise 10.3 · Find and fix a slow leak

**Problem.** The checkout service's old generation has a rising floor, the [§8](#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size) picture: after every collection a little more is left than the time before. The code below is what shipped. Each request opens a `RequestSession` (its cart, serialized, 2 KB in the lab), subscribes a `RepriceListener` for that session to a `PriceFeed` that lives in a static field, and keeps the session in a map by request id. Prove that it leaks, find the leaking classes with tools rather than by reading the code, capture the evidence a heap analyser needs, fix the service, prove the fix with the same measurements, and make sure that the next leak, whatever it is, ends the process loudly instead of leaving it half-alive.

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m10/ex3/LeakySessionService.java
    private final Map<Long, RequestSession> sessions = new ConcurrentHashMap<>();

    @Override
    public void handle(long requestId) {
        RequestSession session = new RequestSession(requestId, cartBytes);
        feed.subscribe(new RepriceListener(session)); // the handle that would unsubscribe is dropped here
        sessions.put(requestId, session);
    }
```

```java
// Partial: the API the exercise asks for; each part is one acceptance criterion
public static HistogramDiff parse(List<String> before, List<String> after)   // (2) two GC.class_histogram outputs
public List<ClassGrowth> growth()                                             // (2) classes that grew, the most first
public List<ClassGrowth> classPathGrowth()                                    // (2) the same, without the JDK's classes
public final class FixedSessionService implements SessionService             // (4) the fix
```

**Constraints.** Every measurement runs in a child JVM with fixed flags (route R4 of the lab): `-Xmx64m` and the Serial collector, where `System.gc()` is a full collection of both generations, so each reading after a round is the floor, not a point on the saw-tooth. The traffic comes in rounds of 500 requests driven by a test-side main, `SessionTraffic`. Histograms come from `jcmd <pid> GC.class_histogram` against the running child (route R6), and the heap dump from `HotSpotDiagnosticMXBean.dumpHeap` inside it; no test parses HPROF. The fix keeps the feature: a recent session is still readable by request id, and a live session still receives price updates. Assertions use wide margins and invariants (a rise of more than half a megabyte per round of about 1 MB kept; a peak that does not climb), never one exact byte count of the heap.

**Acceptance criteria.**
- [ ] (1) Over 10 rounds, the shipped service raises the old generation's usage after collection (`MemoryPoolMXBean.getCollectionUsage`) by more than 0.5 MB every round.
- [ ] (2) `HistogramDiff.parse(before, after)` reads two class histograms of one JVM, skips the lines that are not rows, adds up a class name that has two rows, drops classes that did not grow, and ranks the rest by instance growth, then byte growth. On histograms taken around three rounds of the shipped service, the top two class-path classes are `RequestSession` and `RepriceListener`, each grown by exactly 1,500 instances.
- [ ] (3) A live heap dump taken in the child with `dumpHeap` after the rounds is a non-empty `.hprof` file that starts with the HPROF header; the shipped service's dump is more than 5 MB larger than the fixed service's.
- [ ] (4) `FixedSessionService` keeps the floor flat over the same rounds (the peak of the second half is at most 0.5 MB above the peak of the first half), its histogram diff contains neither session class, and it never holds more sessions or listeners than its capacity.
- [ ] (5) With `-XX:+ExitOnOutOfMemoryError` and 1,000 rounds asked, the shipped service ends with exit code 3 and the line `Terminating due to java.lang.OutOfMemoryError: Java heap space`, after at least 10 rounds and before the last.

<details><summary>Hint 1</summary>

Measure before you read code. "Memory is high" proves nothing ([Q10.21](#q10-21)); the evidence of a leak is the floor after collections rising round over round, and [§8](#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)'s `PostGcOccupancy` already reads it. Then compare two histograms by class name, not by rank: in every histogram `[B` and the JDK's containers sit at the top, so the question is not "who is big" but "who grew in step with the requests", and the histogram's module column tells the JDK's classes from yours.

</details>

<details><summary>Hint 2</summary>

Count the references to one session before you fix anything. The map holds it, and so does the listener the feed holds. A fix that bounds the map and leaves the subscription open keeps every session reachable through the feed, and the floor keeps rising. Ask who *owns* the subscription: whatever evicts a session must also close its subscription, in the same step.

</details>

<details><summary>Worked solution</summary>

**Approach.** Treat it as the incident it would be: confirm the leak with the cheapest signal, name the classes with histograms, capture a dump for the question histograms cannot answer (who holds them), fix the ownership, re-run the same measurements, and arm the process so that a missed leak ends it.

1. **Confirm it is a leak.** `SessionTraffic` runs rounds of 500 requests, publishes one price, calls `System.gc()` and prints the old generation's usage after that collection ([§8](#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size), `PostGcOccupancy`) [Doc: Java 25 API, MemoryPoolMXBean](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/MemoryPoolMXBean.html). In a manual run of the shipped service (2026-12-16, JDK 25.0.5.1, one run) the floor went from 2,518,304 bytes after round 1 to 12,532,776 after round 10, about 1.1 MB per round: 500 carts of 2 KB plus the objects around each one. A working set would have levelled off after the first round; this one has no ceiling but the heap.
2. **Name the classes.** Take one histogram after a warm-up round and another three rounds later, and subtract them by class name. Objects move between collections, so two histograms are compared as aggregates, never object by object ([§8](#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size), "Comparing over time"). HotSpot prints one row per loaded class, so a name loaded by two class loaders has two rows, which the diff adds up; and it prints the `(module@version)` column only for classes of a named module [Src: HotSpot jdk-25-ga, heapInspection.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/memory/heapInspection.cpp). For an application on the class path, a row without a module is the application's or one of its libraries': that is `classPathGrowth()`. The rows are parsed by [§5](#5-the-diagnostic-command-line-tools-jcmd-jstack-jmap-jstat-and-jinfo)'s `ClassHistogramRow`.
3. **Find who holds them.** A histogram says what grew, not why it is alive. A live dump does: `dumpHeap(file, true)` in the child after the rounds ([§8](#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)'s `HeapDumps`). Opened in a heap analyser, the path to GC roots of one `RequestSession`, with weak and soft references excluded [Doc: Eclipse MAT, Path to GC Roots](https://github.com/eclipse-mat/mat/blob/master/plugins/org.eclipse.mat.ui.help/reference/inspections/path_to_gc_roots.html), follows the references the code creates: the static `PRICES` feed → its listener set → a `RepriceListener` → the session, and the service's map → a node → the session. Two paths with no object in common below the roots mean, by the definition of a dominator, that neither the feed nor the map dominates the sessions [Doc: Eclipse MAT, Dominator Tree](https://github.com/eclipse-mat/mat/blob/master/plugins/org.eclipse.mat.ui.help/concepts/dominatortree.html): neither holder shows the sessions in its retained size, and removing either one alone frees nothing. That is why the leak is easier to see as "many small objects of one class", the second kind of suspect in MAT's report [Doc: Eclipse MAT, Running Leak Suspect Report](https://github.com/eclipse-mat/mat/blob/master/plugins/org.eclipse.mat.ui.help/tasks/runningleaksuspectreport.html), than as one big owner.
4. **Fix the ownership.** Both references must go, and they must go together. `OpenSession` pairs a session with its `Subscription`; `RecentSessions` is an access-ordered `LinkedHashMap` whose `removeEldestEntry` evicts the least recently used entry once the map is over capacity, the LRU idiom of [04 §4](04-java-collections-internals.md#4-ordered-and-special-purpose-maps) [Src: JDK 25, java.util.LinkedHashMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/LinkedHashMap.java), and closes the evicted entry, which removes its listener from the feed. The override only closes the value and leaves the removal to the map: the Javadoc allows `removeEldestEntry` to change the map itself only if it then returns `false` [Doc: Java 25 API, LinkedHashMap.removeEldestEntry](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/LinkedHashMap.html#removeEldestEntry(java.util.Map.Entry)). The methods are `synchronized`, because in access order even `get` relinks the list ([04 §4](04-java-collections-internals.md#4-ordered-and-special-purpose-maps)).
5. **Prove the fix with the same measurements.** Same rounds, same flags: the floor must stop climbing, and the diff must stop naming the session classes.
6. **Make the next leak loud.** With `-XX:+ExitOnOutOfMemoryError` the JVM ends at the first heap-exhaustion error with exit code 3 and a `Terminating due to` line ([§9](#9-outofmemoryerror-kinds-and-what-each-one-means)), so the orchestrator restarts it and the incident has a timestamp, instead of a process that keeps answering health checks while its requests fail.

The diff, whole, because criterion 2 is its contract:

```java
package dev.interview.jvm.m10.ex3;

import static java.util.Comparator.comparingLong;
import static java.util.stream.Collectors.toMap;

import dev.interview.jvm.m10.s05.ClassHistogramRow;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

// The difference between two class histograms of the same JVM (`jcmd <pid> GC.class_histogram` or `jmap -histo`),
// compared by class name: which classes gained instances between them, ranked by instance growth, then byte growth.
// Names are the key because objects move between collections, so two histograms can only be compared as aggregates.
// HotSpot prints one row per loaded class, so a name loaded by two class loaders has two rows: they are added up.
public final class HistogramDiff {

    // A class that grew: instances and bytes are the differences, after minus before.
    public record ClassGrowth(String className, String module, long instances, long bytes) {

        // HotSpot prints a module only for classes of a named module (the JDK's own, for a class-path application).
        // No module means the unnamed module: the application and the libraries on its class path.
        public boolean onClassPath() {
            return module.isEmpty();
        }
    }

    private static final Comparator<ClassGrowth> RANKING = comparingLong(ClassGrowth::instances)
            .thenComparingLong(ClassGrowth::bytes)
            .reversed();

    private final List<ClassGrowth> growth;

    private HistogramDiff(List<ClassGrowth> growth) {
        this.growth = growth;
    }

    // Lines that are not histogram rows (the pid line, the header, the separator, the "Total" line) are ignored.
    public static HistogramDiff parse(List<String> before, List<String> after) {
        Map<String, ClassGrowth> earlier = totals(before);
        List<ClassGrowth> grown = totals(after).values().stream()
                .map(later -> minus(later, earlier.get(later.className())))
                .filter(difference -> difference.instances() > 0)
                .sorted(RANKING)
                .toList();
        return new HistogramDiff(grown);
    }

    // Every class that gained instances, the most first.
    public List<ClassGrowth> growth() {
        return growth;
    }

    // The same ranking without the JDK's classes: where a leak in application code shows its own class names.
    public List<ClassGrowth> classPathGrowth() {
        return growth.stream().filter(ClassGrowth::onClassPath).toList();
    }

    private static Map<String, ClassGrowth> totals(List<String> histogram) {
        return ClassHistogramRow.parseAll(histogram).stream()
                .map(row -> new ClassGrowth(row.className(), row.module(), row.instances(), row.bytes()))
                .collect(toMap(ClassGrowth::className, total -> total, HistogramDiff::sum));
    }

    private static ClassGrowth sum(ClassGrowth first, ClassGrowth second) {
        return new ClassGrowth(
                first.className(),
                first.module(),
                first.instances() + second.instances(),
                first.bytes() + second.bytes());
    }

    private static ClassGrowth minus(ClassGrowth later, ClassGrowth earlier) {
        if (earlier == null) {
            return later;
        }
        return new ClassGrowth(
                later.className(),
                later.module(),
                later.instances() - earlier.instances(),
                later.bytes() - earlier.bytes());
    }
}
```
<sub>Source: [labs/jvm/src/main/java/dev/interview/jvm/m10/ex3/HistogramDiff.java](../labs/jvm/src/main/java/dev/interview/jvm/m10/ex3/HistogramDiff.java)</sub>

On the shipped service, the whole ranking of a manual run (2026-12-16, histograms after round 1 and after round 4, one run) read:

```text
java.util.concurrent.ConcurrentHashMap$Node      +3000 instances      +96000 bytes
[B                                               +1500 instances    +3096000 bytes
dev.interview.jvm.m10.ex3.RequestSession         +1500 instances      +48000 bytes
java.lang.Long                                   +1500 instances      +36000 bytes
dev.interview.jvm.m10.ex3.RepriceListener        +1500 instances      +24000 bytes
```

Every row is a multiple of the 1,500 requests, which is the signature of a per-request leak, and the rows read like the code: 3,000 map nodes, because each session is in two `ConcurrentHashMap`s (the service's map and the feed's listener set, a key set view of a `ConcurrentHashMap` [Doc: Java 25 API, ConcurrentHashMap.newKeySet](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ConcurrentHashMap.html#newKeySet())); one cart `byte[]` and one boxed `Long` key per request. The class-path view keeps the two lines that name the application, and that is where the hunt goes next.

The fix: the service pairs each session with its subscription, and the bounded map owns the pair.

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m10/ex3/FixedSessionService.java
    @Override
    public void handle(long requestId) {
        RequestSession session = new RequestSession(requestId, cartBytes);
        sessions.put(new OpenSession(session, feed.subscribe(new RepriceListener(session))));
    }
```

```java
package dev.interview.jvm.m10.ex3;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

// A bounded map of open sessions that evicts the least recently used one (a LinkedHashMap in access order with
// removeEldestEntry) and closes what it evicts, so the evicted session's listener leaves the feed in the same step.
// Synchronized, because LinkedHashMap is not thread-safe and in access order even get() changes it.
final class RecentSessions {

    private final Map<Long, OpenSession> sessions;

    RecentSessions(int capacity) {
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be positive, got " + capacity);
        }
        this.sessions = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Long, OpenSession> eldest) {
                boolean full = size() > capacity;
                if (full) {
                    eldest.getValue().close();
                }
                return full;
            }
        };
    }

    synchronized void put(OpenSession open) {
        Optional.ofNullable(sessions.put(open.session().requestId(), open)).ifPresent(OpenSession::close);
    }

    synchronized Optional<RequestSession> get(long requestId) {
        return Optional.ofNullable(sessions.get(requestId)).map(OpenSession::session);
    }

    synchronized int size() {
        return sessions.size();
    }
}
```
<sub>Source: [labs/jvm/src/main/java/dev/interview/jvm/m10/ex3/RecentSessions.java](../labs/jvm/src/main/java/dev/interview/jvm/m10/ex3/RecentSessions.java)</sub>

With the fix, the same manual run gave floors of 2,549,424, 3,748,504, 3,750,760, then 2,609,600 and 3,737,600 alternately up to round 10 (2026-12-16, one run): the working set of 500 sessions moves as survivors are compacted, and does not climb. The fixed service's diff around the same three rounds had no class-path class at all; its top row was `java.lang.Long` with 128 more instances, and the cause is not a leak. `Long.valueOf` "will always cache values in the range -128 to 127" [Doc: Java 25 API, Long.valueOf(long)](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Long.html#valueOf(long)), so after round 1, when the cache held requests 0 to 499, 128 of its 500 keys were the shared cached instances; after round 4 it held requests 1,500 to 1,999, 500 keys of their own. A diff is a lead, never a verdict: a small constant difference with an explanation is not a trend. The live dumps after ten rounds were 16,241,426 bytes for the shipped service and 5,894,555 for the fixed one, both created `rw-------` (one manual run, 2026-12-16), and with `-XX:+ExitOnOutOfMemoryError` the shipped service printed its last floor at round 55 (44,760,376 bytes) and ended with exit code 3 about 0.9 s after starting (one manual run).

**How each criterion is met.**
- (1) `shippedServiceRaisesTheFloor` runs ten rounds of the shipped service in a child and asserts that each floor exceeds the previous one by more than 0.5 MB [Lab: SessionLeakTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/ex3/SessionLeakTest.java).
- (2) `histogramDiffRanksTheLeakingClasses` starts the shipped service with `RunningJvm`, runs one round, takes `jcmd GC.class_histogram`, runs three more rounds, takes another, and asserts that the first two entries of `classPathGrowth()` are `RequestSession` and `RepriceListener` with exactly 1,500 instances each (without `-all`, `GC.class_histogram` does not inspect unreachable objects [Doc: jcmd man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html), so garbage from the rounds does not blur the count, and it is exact). The fixtures `ranksByInstanceGrowth` (ties broken by bytes; the pid line, the header, the separator and the `Total` line skipped) and `classPathGrowth` (JDK rows left out, a class with two rows added up, a class that shrank dropped) cover what one real run does not show [Lab: SessionLeakTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/ex3/SessionLeakTest.java) [Lab: HistogramDiffTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/ex3/HistogramDiffTest.java).
- (3) `heapDumpOfTheChild` runs ten rounds of each service with a dump directory, reads the `dump <path>` line, and asserts a regular `.hprof` file whose first bytes are `JAVA PROFILE 1.0.2`, the shipped one more than 5 MB larger than the fixed one [Lab: SessionLeakTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/ex3/SessionLeakTest.java).
- (4) `fixedServiceKeepsTheFloorFlat` asserts the peak rule over the fixed service's ten floors, the rule [§8](#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)'s `PostGcOccupancyTest` uses for its bounded run; `histogramDiffAfterTheFix` asserts that neither session class appears anywhere in the fixed service's diff; `fixedServiceIsBounded` runs 1,000 requests in-process against both services and asserts 1,000 sessions and 1,000 listeners for the shipped one, 100 of each for the fixed one with capacity 100, the oldest session evicted, and the newest still repriced by the feed [Lab: SessionLeakTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/ex3/SessionLeakTest.java).
- (5) `exitsOnOutOfMemory` asks for 1,000 rounds with `-XX:+ExitOnOutOfMemoryError` and asserts exit code 3, the `Terminating due to java.lang.OutOfMemoryError: Java heap space` line, and between 10 and 999 round lines [Lab: SessionLeakTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/ex3/SessionLeakTest.java). The rig handles requests on its main thread, so without the flag the error would end `main` and with it the JVM; in a real service it lands on one request thread and the process runs on, half-alive, which is what [§9](#9-outofmemoryerror-kinds-and-what-each-one-means)'s pool test shows [Lab: PoolOomTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s09/PoolOomTest.java).

All 9 tests were green in 3 of 3 runs (2026-12-16), so no criterion needed the weaker fallback of the plan ("rises between the first and last round").

**Alternative approach:** weak references instead of explicit ownership. The feed could hold its listeners in `Collections.newSetFromMap(new WeakHashMap<>())`, and the session cache could be a `WeakHashMap`, so that the collector removes entries nobody else references [Doc: Java 25 API, WeakHashMap](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/WeakHashMap.html) ([09 §7](09-jvm-garbage-collection.md#7-reference-types-cleaner-and-the-end-of-finalization)). **Trade-offs:** in this design nothing but the feed references a `RepriceListener`, so a weakly held listener is collectable at once, and the session silently stops receiving prices after the next collection: the leak becomes lost updates. A `WeakHashMap` keyed by boxed request ids is worse: `Long` keys from -128 to 127 are the permanently cached instances, so those entries are never cleared, and the other keys are referenced by nothing but the map, so their entries go at any collection, long before the checkout ends. Weak maps fit one case, metadata attached to an object whose lifetime someone else already owns, with values that do not refer back to their keys ([Q04.18](04-java-collections-internals.md#q04-18)). Explicit ownership, as in the worked solution, gives a bound you can size and a release you can test (`fixedServiceIsBounded`); the price is that every code path that opens a session must hand it to the owner, which is a code-review rule, not something the collector enforces.

**Interviewer follow-ups.**
- *"The floor rises, but the class-path diff is empty. Now what?"* The growing objects are the JDK's or a library's on the module path: read the full `growth()` ranking, then take a live dump and follow the path to GC roots of an instance of the top class, because its holder is usually yours (a `ThreadLocal` value on a pooled thread, a class loader kept by one reference after a redeploy, [§8](#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size), "The usual culprits"). If the heap floor is flat and the process still grows, the leak is not in the heap at all: native memory, which [§10](#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)'s Native Memory Tracking separates by category.
- *"Could CI have caught this?"* Yes, with this exercise's criteria 1 and 4 as a test: a fixed number of rounds in a small heap with a fixed collector, a forced full collection per round, and an assertion on the trend with a wide margin. In the lab each child of `SessionLeakTest` runs well under a second. It catches per-request retention on the paths the test drives; it cannot catch a leak that needs production's traffic mix, which is why the post-collection floor is also a production metric with a trend alert ([§8](#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size), Failure modes).
- *"Production has a 24 GB heap. Do you still dump it?"* Not first. Two histograms under traffic cost a heap walk and a few kilobytes, and they named the classes here; a dump costs the same walk plus a file the size of the live heap, and stops the instance while it is written ([§5](#5-the-diagnostic-command-line-tools-jcmd-jstack-jmap-jstat-and-jinfo), Production scenario). Drain the instance, dump to a mounted volume, and analyse on a machine sized for the object count ([§8](#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size), "The analysis machine is too small").
- *"Why not set a bigger heap and restart nightly while you look?"* As a stopgap with a date, yes; as the fix, no. Both keep the reference that leaks and only move the failure ([§8](#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size), Misconceptions). Arm `ExitOnOutOfMemoryError` and `HeapDumpOnOutOfMemoryError` in the meantime, so that if the stopgap is not enough the failure is a clean restart with evidence ([Q10.19](#q10-19)).

**Tests:** [SessionLeakTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/ex3/SessionLeakTest.java) (child JVMs through the test-side main [SessionTraffic](../labs/jvm/src/test/java/dev/interview/jvm/m10/ex3/SessionTraffic.java), `jcmd` histograms, heap dumps, the in-process bound) and [HistogramDiffTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/ex3/HistogramDiffTest.java) (fixtures).

</details>

## Check your understanding
**Explain it back.**
1. To a teammate who says "Java is interpreted, so it will always lose to C++" and wants to mark every method `final`: how a method moves from the interpreter through C1 to C2, what the profile records, how inlining and devirtualization turn a virtual call into class checks plus inlined code, what happens when a third receiver class reaches a hot call site, and what deoptimization does when a bet fails.
2. To a platform engineer whose new pods answer slowly for the first minute after every deploy: the difference between start-up and warm-up, what CDS, a dynamic archive and the Java 25 AOT cache each store (and that none of them stores compiled code), what a training run is, why a refused cache goes unnoticed, and which of the options shortens which problem.
3. To a developer whose `System.nanoTime()` loop "proves" a 40× speed-up: which JIT behaviours made the number meaningless, what JMH's forks, warm-up iterations, `@State` objects and `Blackhole` each prevent, how to read the error it reports, and which question a benchmark, a load test and a production profile each answer.
4. To an on-call engineer who has never attached to a production JVM: what `jcmd` can do and how it reaches the process, which commands stop every application thread and why a class histogram is one of them, what a continuous JFR recording costs and how to dump its last minutes, and how to read a flame graph without mistaking its width for time.
5. To a teammate holding three thread dumps of a service whose request threads are all busy while CPU is idle: what each thread state and lock line means, why `RUNNABLE` can be a thread waiting on a socket, which deadlocks the JVM reports and which it cannot see, and how the dumps tell a deadlock from pool starvation.
6. To an SRE whose pods die at peak hour, sometimes with an `OutOfMemoryError` and sometimes with exit code 137 and a flat heap: what each of the seven messages names, how a kernel kill differs from a Java error, what Native Memory Tracking shows and misses, why a bigger `-Xmx` can make things worse, and how to tell a leak from a large working set before taking a heap dump.

**Flashcards.**

<details><summary>A hot interface call has seen three implementations, in comparable shares. What does C2 compile there?</summary>

An ordinary virtual call, and nothing behind it is inlined; with one or two classes it would have compiled class checks plus inlined code ([Q10.03](#q10-03)).

</details>

<details><summary>Does the Java 25 AOT cache contain compiled machine code?</summary>

No: it holds classes already loaded and linked, plus method profiles; each production JVM still compiles its hot methods, only sooner ([Q10.07](#q10-07)).

</details>

<details><summary>A benchmark method computes a value and never returns or consumes it. What does it measure?</summary>

Possibly nothing: the JIT can delete work whose result is unused. Return the value or pass it to a `Blackhole` ([Q10.10](#q10-10)).

</details>

<details><summary>Which of these stop every application thread: <code>jcmd VM.flags</code>, <code>jcmd Thread.print</code>, <code>jcmd GC.class_histogram</code>?</summary>

The thread dump and the class histogram: both are safepoint operations, and the histogram first runs a full collection unless `-all` is given. `VM.flags` reads the flags directly ([Q10.12](#q10-12)).

</details>

<details><summary>A thread is blocked reading from a socket. What state does the thread dump show?</summary>

`RUNNABLE`: the state only says the thread is not waiting for a Java lock or condition, and the JVM cannot tell computing from waiting in native code ([Q10.16](#q10-16)).

</details>

<details><summary>The class histogram's first row is <code>byte[]</code>. Is that the leak?</summary>

Rarely: a histogram ranks shallow sizes, so arrays and containers come first. The leak is the class that keeps growing and the object that retains it, found through the dominator tree and the path to GC roots ([Q10.20](#q10-20)).

</details>

<details><summary>Heap usage reaches 90% before every collection. Is it a leak?</summary>

Not by itself: the signal is the old-generation occupancy after collections, as a trend over hours. A rising floor is a leak; a floor that stays level is a working set ([Q10.21](#q10-21)).

</details>

<details><summary>No <code>-XX:MaxDirectMemorySize</code> is set. How much direct-buffer memory may the JVM allocate?</summary>

As much as the maximum heap size, `Runtime.maxMemory()`, on top of the heap itself ([Q10.23](#q10-23)).

</details>

<details><summary>A pod restarts with exit code 137 and the reason <code>OOMKilled</code>. Should you raise <code>-Xmx</code>?</summary>

No: the kernel killed the whole process with `SIGKILL` (128 + 9) for crossing the container limit, and a bigger heap leaves less room for the memory outside it that grew ([Q10.25](#q10-25)).

</details>

<details><summary>A container has a CPU limit of 1.5. What does <code>Runtime.availableProcessors()</code> return?</summary>

2: the JVM rounds the quota up to whole processors and sizes its GC threads and the common `ForkJoinPool` from that ([Q10.28](#q10-28)).

</details>

## Connections
- **Builds on:** [08. JVM memory and class loading § 1. Runtime data areas](08-jvm-memory-and-class-loading.md#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory), the areas whose budget [§9](#9-outofmemoryerror-kinds-and-what-each-one-means) reads from each error message and [§10](#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking) measures with Native Memory Tracking, including the code cache that [§1](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation) fills; [§ 3. Allocation](08-jvm-memory-and-class-loading.md#3-allocation-tlabs-escape-analysis-and-scalar-replacement), the escape analysis that is one of C2's optimizations in [§2](#2-what-the-jit-does-inlining-devirtualization-intrinsics-and-deoptimization); [§ 4. Class loading, linking and initialization](08-jvm-memory-and-class-loading.md#4-class-loading-linking-and-initialization), the start-up work that [§3](#3-warm-up-and-start-up-class-data-sharing-and-the-ahead-of-time-cache)'s archives and AOT cache move to a training run; [Q08.18](08-jvm-memory-and-class-loading.md#q08-18), the class-loader leak behind [§9](#9-outofmemoryerror-kinds-and-what-each-one-means)'s `Metaspace` message; [09. JVM garbage collection § 1. Reachability](09-jvm-garbage-collection.md#1-reachability-gc-roots-and-what-a-collector-guarantees), the reason a leak is a live reference that [§8](#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)'s path to GC roots can name; [§ 8. Sizing and tuning](09-jvm-garbage-collection.md#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs), the heap sizing and GC log that [§10](#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking) proves against the container budget and [§11](#11-a-troubleshooting-playbook-cpu-spikes-slow-leaks-and-peak-hour-oom) reads first; [§ 9. Safepoints](09-jvm-garbage-collection.md#9-safepoints-and-time-to-safepoint), the stop that [§5](#5-the-diagnostic-command-line-tools-jcmd-jstack-jmap-jstat-and-jinfo)'s dumps and histograms require and the second suspect in [Q10.30](#q10-30); [01. OOP fundamentals § 8. Polymorphism](01-java-oop-fundamentals.md#8-polymorphism-overloading-overriding-and-dispatch), the virtual dispatch that [§2](#2-what-the-jit-does-inlining-devirtualization-intrinsics-and-deoptimization) devirtualizes; [05. Lambdas, streams and `Optional` § 2. How lambdas compile](05-java-lambdas-streams-optional.md#2-how-lambdas-compile-and-capture-invokedynamic-and-effectively-final), the `invokedynamic` bootstrap that [§3](#3-warm-up-and-start-up-class-data-sharing-and-the-ahead-of-time-cache) counts as start-up work and the AOT cache resolves ahead of time; [06. Exceptions, strings and I/O § 4. The JVM's errors](06-java-exceptions-strings-io.md#4-custom-exceptions-the-cost-of-stack-traces-and-the-jvms-errors) and [§ 5. Uncaught exceptions](06-java-exceptions-strings-io.md#5-exceptions-at-boundaries-and-uncaught-exceptions), the `OutOfMemoryError` as an `Error` that ends one thread, which [§9](#9-outofmemoryerror-kinds-and-what-each-one-means) turns into a diagnosis per message.
- **Read next:** [11. Threads and the JMM](11-concurrency-threads-and-jmm.md), because the threads this module reads in dumps, samples in profiles and counts in native memory are created, coordinated and leaked there: the thread life cycle behind [§7](#7-thread-dumps-states-deadlocks-and-contention)'s states, and the `ThreadLocal` values on pooled threads that [§8](#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size) lists among the usual leak owners.
- **Uses these ideas later:** [12. Locks, atomics and concurrent collections](12-concurrency-locks-atomics-collections.md) (deadlock theory and lock ordering for the cycles that [§7](#7-thread-dumps-states-deadlocks-and-contention) only detects, and the `park`-based locks behind JFR's `ThreadPark` events); [13. Executors and `CompletableFuture`](13-concurrency-executors-and-completablefuture.md) (bounded pools, the cure for [Q10.18](#q10-18)'s starvation and for the thread explosion in [Q10.29](#q10-29)); [14. Virtual threads](14-concurrency-virtual-threads.md) (`Thread.dump_to_file` for dumps with millions of threads, and carriers that take a hot virtual thread's CPU time in [§11](#11-a-troubleshooting-playbook-cpu-spikes-slow-leaks-and-peak-hour-oom)); [21. Spring Boot Actuator and operations](21-spring-boot-actuator-and-operations.md) (Boot's packaging of [§3](#3-warm-up-and-start-up-class-data-sharing-and-the-ahead-of-time-cache)'s AOT cache, with a training run that exits once the context is refreshed, native images, and [§7](#7-thread-dumps-states-deadlocks-and-contention)'s thread dumps served over HTTP through Actuator); [42. Resilience patterns](42-resilience-patterns.md) (timeouts, bounded backlogs and hedged requests against the tail amplification of [Q10.30](#q10-30)); [44. Observability: logging, metrics and SLOs](44-observability-logging-metrics-slos.md) (the percentile dashboards and the post-collection floor that [§11](#11-a-troubleshooting-playbook-cpu-spikes-slow-leaks-and-peak-hour-oom) reads in its first five minutes); [49. Containers, Kubernetes and AWS](49-containers-kubernetes-and-aws.md) (requests, limits and startup probes, the pod side of [§10](#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)'s `OOMKilled` and [Q10.08](#q10-08)'s restart loop); [54. Architect production scenarios](54-architect-production-scenarios.md) (cross-tier bottleneck drills that start from [§11](#11-a-troubleshooting-playbook-cpu-spikes-slow-leaks-and-peak-hour-oom)'s playbook).
- **Comparisons:** [Angular guide, 31. Performance § 1. Measure first](../../angular-fullstack-guide/modules/31-performance.md#1-measure-first-the-loop-lab-versus-field-and-what-each-tool-answers), whose lab-versus-field split is [Q10.11](#q10-11)'s benchmark-versus-production-profile choice, and whose DevTools flame chart runs along time while [§6](#6-profiling-with-jdk-flight-recorder-and-mission-control)'s flame graph sorts by share of samples, so the same picture is read two ways. [§ 8. Memory leaks](../../angular-fullstack-guide/modules/31-performance.md#8-memory-leaks-heap-snapshots-detached-nodes-and-the-devtools-workflow), where two heap snapshots compared after repeating one action and a retainer path to the first object you own are the browser's form of [§8](#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)'s histogram diff and path to GC roots, and where the leaked detached DOM node plays the part of the session left in a long-lived map.
