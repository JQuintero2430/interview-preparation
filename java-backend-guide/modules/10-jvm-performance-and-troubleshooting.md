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
<!-- TASK: SEC-M10-01 -->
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

The test asserts the path through the tiers and that exactly one version, the tier-3 one, was retired:

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m10/s01/TieredCompilationTest.java
    @Test
    @DisplayName("M10 §1 · a hot method is compiled at tier 3 and then at tier 4, which retires the tier-3 code")
    void hotMethod_goesFromTier3ToTier4() throws Exception {
        List<CompilationLine> lines = compilations("calls", SQUARE, List.of());

        List<Integer> compiledTiers = lines.stream()
                .filter(CompilationLine::installedCode)
                .map(CompilationLine::tier)
                .toList();
        assertThat(compiledTiers).containsExactly(3, 4);
        assertThat(lines)
                .filteredOn(CompilationLine::madeNotEntrant)
                .singleElement()
                .satisfies(retired -> assertThat(retired.tier()).isEqualTo(3));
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
<!-- /TASK: SEC-M10-01 -->

## 2. What the JIT does: inlining, devirtualization, intrinsics and deoptimization
<!-- TASK: SEC-M10-02 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M10-02 -->

## 3. Warm-up and start-up: class data sharing and the ahead-of-time cache
<!-- TASK: SEC-M10-03 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M10-03 -->

## 4. Microbenchmarking with JMH, and why naive timing lies
<!-- TASK: SEC-M10-04 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M10-04 -->

## 5. The diagnostic command-line tools: `jcmd`, `jstack`, `jmap`, `jstat` and `jinfo`
<!-- TASK: SEC-M10-05 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M10-05 -->

## 6. Profiling with JDK Flight Recorder and Mission Control
<!-- TASK: SEC-M10-06 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M10-06 -->

## 7. Thread dumps: states, deadlocks and contention
<!-- TASK: SEC-M10-07 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M10-07 -->

## 8. Heap dumps and memory leaks: capture, dominator trees and retained size
<!-- TASK: SEC-M10-08 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M10-08 -->

## 9. `OutOfMemoryError` kinds and what each one means
<!-- TASK: SEC-M10-09 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M10-09 -->

## 10. Containers and native memory: OOMKilled vs Java OOM, and Native Memory Tracking
<!-- TASK: SEC-M10-10 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M10-10 -->

## 11. A troubleshooting playbook: CPU spikes, slow leaks and peak-hour OOM
<!-- TASK: SEC-M10-11 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M10-11 -->

## Summary
<!-- TASK: CLOSE-M10 -->
<!-- /TASK: CLOSE-M10 -->

## Question bank

<!-- TASK: QB-M10-01 -->
<a id="q10-01"></a>
### Q10.01 · Concept · How does the JVM run your bytecode: the interpreter, C1, C2 and tiered compilation

<a id="q10-02"></a>
### Q10.02 · Output · What does `-XX:+PrintCompilation` print for this hot method and this long loop: tiers, `%` and "made not entrant"

<a id="q10-03"></a>
### Q10.03 · Concept · Inlining and devirtualization: monomorphic, bimorphic and megamorphic call sites, and why a third implementation can slow a hot path

<a id="q10-04"></a>
### Q10.04 · Bug hunt · A hot method gets slower every time a rare error path runs: find the deoptimization

<a id="q10-05"></a>
### Q10.05 · Concept · The code cache: what it holds, segmented code cache, and what happens when it fills

<a id="q10-06"></a>
### Q10.06 · Concept · Warm-up: why the first requests after a deploy are slow, and the options (warm-up traffic, readiness, AOT cache profiles)

<a id="q10-07"></a>
### Q10.07 · Difference · CDS vs AppCDS vs dynamic archives vs the AOT cache vs a GraalVM native image

<a id="q10-08"></a>
### Q10.08 · Production scenario · Start-up takes 40 s on 1-CPU pods and the probe restarts the pod in a loop: what the JVM side can fix

<!-- /TASK: QB-M10-01 -->

<!-- TASK: QB-M10-02 -->
<a id="q10-09"></a>
### Q10.09 · Bug hunt · This `System.nanoTime()` loop "proves" a 40× speed-up: find what it really measured

<a id="q10-10"></a>
### Q10.10 · Concept · How JMH makes a benchmark fair: forks, warm-up and measurement iterations, modes, state scopes and `Blackhole`

<a id="q10-11"></a>
### Q10.11 · Trade-off · Microbenchmark vs load test vs production profile: which question each one answers

<a id="q10-12"></a>
### Q10.12 · Concept · `jcmd`, `jstack`, `jmap`, `jstat` and `jinfo`: what each does, the attach mechanism, and which commands stop the application

<a id="q10-13"></a>
### Q10.13 · Concept · JDK Flight Recorder: events, settings, continuous recording, dumping on demand, and its overhead

<a id="q10-14"></a>
### Q10.14 · Difference · Sampling vs instrumenting profilers, safepoint bias, and where JFR and async-profiler fit

<a id="q10-15"></a>
### Q10.15 · Concept · Reading a CPU profile and an allocation profile: flame graphs, hot methods vs hot paths, and allocation sites

<!-- /TASK: QB-M10-02 -->

<!-- TASK: QB-M10-03 -->
<a id="q10-16"></a>
### Q10.16 · Concept · Thread states in a dump: RUNNABLE, BLOCKED, WAITING, TIMED_WAITING, and what each lock line means

<a id="q10-17"></a>
### Q10.17 · Output · Read this thread dump: which threads are deadlocked, on which locks, and which thread would you look at first?

<a id="q10-18"></a>
### Q10.18 · Production scenario · Every request thread is busy, CPU is idle and latency explodes: three thread dumps show pool starvation

<a id="q10-19"></a>
### Q10.19 · Design · A diagnostics policy for production: which flags, recordings and logs are on before the incident, and where artifacts go

<a id="q10-20"></a>
### Q10.20 · Concept · Shallow vs retained size, the dominator tree and paths to GC roots: how a heap analyser finds a leak

<a id="q10-21"></a>
### Q10.21 · Difference · A leak vs a large working set: post-GC occupancy trends, and why "memory is high" proves nothing

<a id="q10-22"></a>
### Q10.22 · Production scenario · Memory grows for four days, then `OutOfMemoryError`: the leak hunt from histograms to a heap-dump diff

<!-- /TASK: QB-M10-03 -->

<!-- TASK: QB-M10-04 -->
<a id="q10-23"></a>
### Q10.23 · Concept · `OutOfMemoryError` kinds: each message, which memory ran out, and the first evidence to collect

<a id="q10-24"></a>
### Q10.24 · Output · Which `OutOfMemoryError` message does each of these four programs end with?

<a id="q10-25"></a>
### Q10.25 · Difference · OOMKilled (exit 137) vs a Java `OutOfMemoryError`: who stops the process and what evidence each leaves

<a id="q10-26"></a>
### Q10.26 · Concept · Native Memory Tracking: summary, detail, baseline and diff, and what NMT cannot see

<a id="q10-27"></a>
### Q10.27 · Production scenario · The heap is flat but RSS grows until the pod is OOMKilled at peak hour: hunting off-heap growth

<a id="q10-28"></a>
### Q10.28 · Concept · What the JVM learns from the container: `Runtime.availableProcessors()`, `maxMemory()`, CPU limits and the pools sized from them

<a id="q10-29"></a>
### Q10.29 · Production scenario · One pod at 100% CPU: from `top -H` to a thread dump to the method, and the usual causes

<a id="q10-30"></a>
### Q10.30 · Trade-off · p50 is fine and p99 is bad: the order in which to rule out GC, safepoints, locks, pools and downstream calls

<!-- /TASK: QB-M10-04 -->

## Hands-on exercises

<!-- TASK: EX-M10-01 -->
<a id="ex10-1"></a>
### Exercise 10.1 · Benchmark it right
<!-- /TASK: EX-M10-01 -->

<!-- TASK: EX-M10-02 -->
<a id="ex10-2"></a>
### Exercise 10.2 · A thread-dump analyser
<!-- /TASK: EX-M10-02 -->

<!-- TASK: EX-M10-03 -->
<a id="ex10-3"></a>
### Exercise 10.3 · Find and fix a slow leak
<!-- /TASK: EX-M10-03 -->

## Check your understanding
<!-- TASK: CLOSE-M10 -->
<!-- /TASK: CLOSE-M10 -->

## Connections
<!-- TASK: CLOSE-M10 -->
<!-- /TASK: CLOSE-M10 -->
