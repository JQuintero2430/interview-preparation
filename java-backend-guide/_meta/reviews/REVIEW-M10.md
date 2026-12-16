# REVIEW-M10

- Route: a fresh read-only subagent (general-purpose, model sonnet), launched by S20261216-1201-claudecode-cloud. That session is different from every `Done by` session of M10's module tasks (PLAN-M10 S20261210-1801 through CLOSE-M10 S20261216-0601); before the review it ran only HOUSE-26 and HOUSE-27, which are link edits in other modules. As RUN.md §4 requires, the subagent received only these inputs: `modules/10-jvm-performance-and-troubleshooting.md`, `_meta/modules/M10.md`, `_meta/QUALITY-BAR.md` and `STYLE-GUIDE.md`. It could also read the lab files and modules that the module links to, to check claims. It ran no `mvn`.
- Date: 2026-12-16. Module state: closed by CLOSE-M10 (S20261216-0601). Incoming links were narrowed by HOUSE-26 and HOUSE-27. The module has 0 `TASK:` markers, 11 sections, 30 questions, 3 exercises and 5 Production scenario questions.
- Commands the reviewer ran (summary):
  - `module-stats.mjs` → row 10: 30 Q, 3 Ex, 5 PS, no flags. The mix is Concept 13, Production scenario 5, Difference 4, Output 3, Bug hunt 2, Trade-off 2, Design 1.
  - `check-links.mjs --planned` → all links resolve.
  - QUALITY-BAR greps:
    - `TASK:` 0.
    - Q, Short, Full, Follow-ups and Trap each appear 30 times.
    - Each of the 7 concept subsections appears 11 times.
    - Mermaid 11, Framework vs language 4, Version notes 9, Production scenario callouts 5, Security 12.
    - Basis tags: Doc 491, Lab 456, Src 384, Unverified 0.
    - Contents has 16 links = 17 `##` headings − 1.
    - C8: all 237 URLs are in SOURCES.md. C9: all 36 ledger IDs from the plan are in the `<!-- ledger -->` lines.
  - Snippet checker: 43 Excerpts appear in order in their lab files; 15 Completes are byte-identical to their files; 2 Partials; 1 block is unmarked (finding 1).
  - `/opt/jdk-25/bin/java` (25.0.5.1) checks all matched the module:
    - `PrintFlagsFinal` defaults: CICompilerCount per CPU count, the tier thresholds, the code-cache sizes, the inlining limits, the trap limits, and the manageable HeapDump flags.
    - Removed flags are rejected as unrecognized.
    - The Q10.02 and Q10.24 outputs were reproduced.
    - `ExitOnOutOfMemoryError` exits with code 3.
    - The array-size, native-thread and NMT-off messages appear as the module states.
    - `jcmd help` and the Impact levels match.
    - The deadlock dump format matches.
    - Common-pool parallelism per CPU count matches.
  - Sources checked by `curl`, all matching:
    - jdk-17, 21, 24 and 25-ga HotSpot and JDK sources;
    - JMH 1.37 `Defaults` and its profilers;
    - the man pages;
    - JEPs 341, 444, 451, 483, 509, 514, 515, 518, 520 and 544;
    - release notes, the Troubleshooting Guide, the async-profiler README, and the cgroup v2 and Kubernetes documentation.
  - About 85 claims were checked, and 0 were wrong.
- Main-session spot checks (S20261216-1201):
  - Finding 1: l.4220 reads "**Code.** The loop as deployed, and the fix (illustrative partial):", and the block has no `// Partial:` line.
  - Finding 3: `grep -v '<!-- ledger' … | grep -c '<source-slug>-'` → 23 lines; l.1337 contains "decision 22".
  - Finding 4: `grep -n 'JEP 544'` → l.236 and l.731 (Version notes), and l.559, l.747 and l.3059 (body).
- **Verdict: CHANGES_REQUIRED** (0 BLOCKER · 0 MAJOR · 4 MINOR · 5 NIT). The findings became four tasks: FIX-M10-01 (finding 1), FIX-M10-02 (findings 2, 4, 7), FIX-M10-03 (finding 3) and FIX-M10-04 (findings 5, 6, 8, 9). No finding was rejected.

## Findings (transcribed from the reviewer's report)

1. **MINOR** · C7 / STYLE-GUIDE §7.3 · Q10.29 Code, l.4222–4236 (the block that starts `// As deployed: spins at 100% of a CPU whenever the queue is empty`).
   - Problem: the block has no `// Partial:` first line and is neither an Excerpt nor a Complete. No lab file backs it. It also carries behavior ("spins at 100%", "parks while empty"), which a Partial may not carry.
   - Fix: move both loops into the lab (`HotThreadsTest` already has a busy loop) and show an Excerpt. Alternatively, mark the block `// Partial: …` and drop the behavioral wording.
2. **MINOR** · C4 / B7 / STYLE-GUIDE §4.2 · status markers are missing at the first mention:
   - `jdk.CPUTimeSample` at l.1315 (the marker is at l.1337);
   - `jdk.MethodTiming` and `jdk.MethodTrace` at l.1316 (the `[Final since Java 25, JEP 520]` marker is only in Version notes, l.1531);
   - JEP 518's change to JFR sampling (l.1335, l.1531, l.1551), which has no `[Changed in Java 25: …]` marker; the l.1551 misconception ("was true until 24") needs one;
   - the AOT cache (l.522), `-XX:AOTCacheOutput` and the JEP 515 profiles, whose `[Final since …]` markers are only in Version notes (l.731).

   Fix: put the marker at each first mention.
3. **MINOR** · G1 / STYLE-GUIDE §3 · reader-facing prose contains internal bookkeeping:
   - 23 lines carry inline ledger-row IDs outside `<!-- ledger -->` comments, for example l.3734, l.3871, l.3909–3915, l.3983, l.4024, l.4026, l.4067, l.4116–4126, l.4203–4210 and l.4278–4284;
   - l.1337 says "(SYLLABUS decision 22)".

   Module 09 has none of these. Fix: delete them; the `<!-- ledger -->` lines already satisfy C9.
4. **MINOR** · STYLE-GUIDE §4.2 and M10 decision 22 ("JEP 544: one Version notes line") · Java 28 content appears outside Version notes: "JEP 544, targeted at Java 28" at l.559 (How it works), l.747 (Misconceptions) and l.3059 (Q10.07). Fix: keep what Java 25 does ("stores no compiled code in 25") and link to the Version notes for JEP 544.
5. **NIT** · B13 · §10 (l.2329–2565) has no `**Security:**` item and no "no security dimension" sentence, although §1, §2 and §4 each have one. Fix: add one sentence. Bounding direct memory or the container limit against hostile input would serve as a Security item.
6. **NIT** · B8 / STYLE-GUIDE §6 · §6 mentions Micrometer and OpenTelemetry in one clause (l.1343) but has no Framework vs language callout, although STYLE-GUIDE §6 names "Micrometer vs the OpenTelemetry API vs JFR". The plan did not require one, so this is borderline. Fix: add a short callout.
7. **NIT** · B14 · the §10 Mermaid (l.2347) uses "RSS" and "NMT" before they are expanded at l.2378 and l.2388. Fix: expand them in the diagram or in the first sentence.
8. **NIT** · C1 · at l.801, the tag `[Src: JMH 1.37, DeadCodeBenchmark_returned_jmhTest generated by the lab build]` links to the benchmark source rather than to generated code. The reviewer did not verify the claim about the generated stub (it reads `nanoTime`, loops, uses a Blackhole and keeps a count). Fix: verify the claim against the JMH 1.37 generator or the generated source, and cite that, or remove the claim.
9. **NIT** · C10 (spirit) · `labs/jvm/src/test/java/dev/interview/jvm/m10/s09/PoolOomProbe.java:53` calls `Thread.sleep(200)` to wait for "runs that never come". This is a negative timing assertion, not synchronization. Fix: add a comment that explains the bound, or use an explicit bounded wait.

Uncertain, not counted:
- The reviewer did not run the lab tests, so the stability of the JIT-dependent assertions is not confirmed by this review (`DevirtualizationTest`, the OSR and tier assertions, Q10.02). HOUSE-25 already tracks one timeout.
- The dated lab observations were not reproduced: the class-load counts, the start-up timings and the round spread.
- The Summary paragraphs are dense, at 409, 447 and 329 words.

## Checked and fine (reviewer's summary)

- A1–A6.
- B1–B7, B9–B12 and B15. B13 passes except for §10 (finding 5).
- C1–C3, C5, C6 and C8–C11 (no `Thread.sleep` used for synchronization; finding 9 is a negative timing assertion). C12 does not apply.
- D1–D9: 30 of 30 questions; 7 type tags with the largest at 43%; no duplicates of other modules' questions; Production scenario answers follow symptoms → hypotheses → evidence → fix → prevention.
- E1–E4: 5–6 criteria per exercise; tests named `Ex10.n · (k)`.
- F1–F4: the Summary agrees with the body.
- G2: every checklist row, ledger row and incoming promise has a home.
- H3–H5.
- Java 26 and 27 appear only in Version notes.

## Resolutions

- Finding 3 → FIX-M10-03 (S20261216-1201, main session): removed 23 inline ledger-row references and "(SYLLABUS decision 22)" from reader-facing prose (24 lines changed). Most were pure parentheticals ("*Why the heap dump on OOM.*"). Three sentences were reworded without adding a new fact: l.3983 "This is the belief that direct memory is independent of `-Xmx`, corrected: …", the Q10.30 follow-up "(the common phrasing "GC spikes latency without high CPU" is precise only as "without high *average* CPU")" and "(tuning follows the log, not the guess)". The `<!-- ledger -->` lines are unchanged. `grep -v '<!-- ledger' … | grep -cE '<source-slug>-[0-9]'` → 0; `grep -c 'SYLLABUS decision'` → 0.
- Findings 2, 4 and 7 → FIX-M10-02 (S20261216-1201, main session), 10 edits. Each marker's text was copied from markers already verified in the module, and each carries a Doc tag in the same paragraph or table row.
  - Finding 2 (markers):
    - The §6 table rows have `jdk.CPUTimeSample` [Experimental in Java 25 …, JEP 509] and `jdk.MethodTiming`/`jdk.MethodTrace` [Final since Java 25, JEP 520], each with its Doc tag.
    - JEP 518 has `[Changed in Java 25: JFR's sampler walks stacks cooperatively, JEP 518]`, in §6 How it works and in the Misconception.
    - The §3 first paragraph has the AOT cache [Final since Java 24, JEP 483] and the profiles [Final since Java 25, JEP 515], with their Doc tags.
    - `-XX:AOTCacheOutput` has [Final since Java 25, JEP 514] at its first mention, in the §3 steps.
  - Finding 4 (Java 28): §3 How it works, the §3 Misconception and Q10.07 now say "for later releases" and link to the Version notes. `grep -n 'JEP 544'` → l.236 and l.731 only, both Version notes.
  - Finding 7 (glosses): the §10 Mental model expands "the resident set size, RSS" and "Native Memory Tracking, NMT" before the diagram.
- Finding 1 → FIX-M10-01 (S20261216-1201, main session), lab route. New `labs/jvm/src/main/java/dev/interview/jvm/m10/s11/PriceRefreshLoops.java`: `spinning` and `parking`, the two loops with `BooleanSupplier`/`Consumer` parameters. New `PriceRefreshLoopsTest` (2 tests):
  - On an empty `ConcurrentLinkedQueue`, the `poll()` loop uses 200 ms of its own CPU time within a bounded wait.
  - The timed-`poll` loop applies an update, reaches `TIMED_WAITING`, uses less than 20 ms of CPU while the test thread spends 200 ms of its own, and ends within its timeout once `running` is false.
  - There is no `Thread.sleep`, and the windows are defined by CPU time.

  Q10.29 Code is now `// Excerpt of …/PriceRefreshLoops.java`, verbatim (checked by script). The answer gained one "In the lab" sentence with the `[Lab: PriceRefreshLoopsTest]` tag, and "(illustrative partial)" is gone. The targeted run passed 3 of 3 times; the full row 3 run for `jvm` exited 0 with 770 tests.
- Findings 5, 6, 8 and 9 → FIX-M10-04 (S20261216-1201, main session):
  - Finding 5: §10 Best practices ends with a "no **Security:** item" sentence. NMT reports and container memory numbers hold reserved and committed sizes per category, not memory contents (`NativeMemoryTrackingTest`), and the sentence links to the sections that cover the data-bearing artifacts: §8 heap dumps, §6 recordings and §9 crash logs.
  - Finding 6: §6 has a Framework vs language callout after "Custom events" that sets JFR apart as part of the JDK (JEP 328, the `jdk.jfr` API) from Micrometer and the OpenTelemetry Java API/SDK, which are libraries. The quotes are from the v1.17.2 and v1.62.0 READMEs, fetched with `curl` (VERSIONS.md versions). The callout links to 44. Callout count 4 → 5.
  - Finding 8: the l.801 claim was verified against the lab build's generated `target/generated-test-sources/test-annotations/…/jmh_generated/DeadCodeBenchmark_returned_jmhTest.java`. It has `result.startTime = System.nanoTime()`, `do { blackhole.consume(…returned()); operations++; } while(!control.isDone)` and `result.stopTime = System.nanoTime()`, and `target/test-classes/META-INF/BenchmarkList` lists the benchmark. The tag now cites JMH 1.37 `BenchmarkGenerator.java`, whose l.658–667 emit those lines, and the text names the generated class.
  - Finding 9: `PoolOomProbe` now has a comment explaining that its 200 ms wait is a negative check (ten periods with no further run) and not synchronization.
  - Three URLs were added to SOURCES.md under 10.
  - Row 3 for `jvm` → exit 0, 770 tests.
