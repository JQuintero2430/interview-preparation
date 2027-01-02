# TASKS

The queue, in order. Pick the next task by RUN.md §4. Status: `todo` / `in_progress` / `done` / `blocked` / `skipped-capability`. A task counts as done only once STATE, TASKS and LOG are updated (RUN.md §6 step 5). Sizes: S, M, L (RUN.md §5). `needs:` is a harness capability (`docker`, `vision`); gates (G1, G2, T1) are in [GATES.md](GATES.md).

## Standard checks

Run from the repository root `/Users/jorge.quintero/IdeaProjects/interview-preparation`. Homebrew Maven defaults to JDK 27, so every Maven command needs `JAVA_HOME` set to JDK 25. Every `mvn` run is serialized (never two at once, never in a subagent). `<lab>` is the Maven module folder named in SYLLABUS §1 (for example `spring-transactions`). Commands copied verbatim from PLANNING.md P5 (all passed on 2026-10-25).

| # | Check | Command | RUN.md §6 step 4 bullet |
|---|---|---|---|
| 1 | Docker probe (decides the variant) | `perl -e 'alarm 20; exec @ARGV or exit 127' docker info` (the `or exit 127` matters: without it a missing `docker` exits 0) | RUN.md §4 capability check |
| 2 | Lab build and tests | `JAVA_HOME=$(/usr/libexec/java_home -v 25) mvn -q -f java-backend-guide/labs/pom.xml -pl <lab> -am verify` | 1: Maven build and tests scoped to the touched lab module (`spotless:check` is bound to `verify`) |
| 3 | No-Docker variant of 2 | the command of row 2 with `-DexcludedGroups=docker` appended | 1, when row 1 fails |
| 4 | Format | `JAVA_HOME=$(/usr/libexec/java_home -v 25) mvn -q -f java-backend-guide/labs/pom.xml -pl <lab> spotless:apply`, then row 2 (or 3) again if it changed files | 2: `spotless:apply` on touched lab modules when Java changed |
| 5 | Links | `node java-backend-guide/labs/tools/check-links.mjs --planned java-backend-guide` | 3: link and anchor check |
| 6 | Stats | `node java-backend-guide/labs/tools/module-stats.mjs` (prints every module; read the touched one with `| grep '^| NN '`; `--strict` only at the finish line) | 4: module statistics |
| 7 | Node tool tests (only when `labs/tools/` changed) | `node --test 'java-backend-guide/labs/tools/*.test.mjs'` | support |
| 8 | Full build (CLOSE, finish line, bootstrap B1) | `JAVA_HOME=$(/usr/libexec/java_home -v 25) mvn -q -f java-backend-guide/labs/pom.xml verify` (append `-DexcludedGroups=docker` without Docker) | RUN.md §8 B1, §13 |

**Shared test helpers (SYLLABUS §9 decision 24, 2026-12-22).** `labs/test-support/` holds `ChildJvm`, `InMemoryCompiler`, `OutputCapture`, `ClassFileView`; `-pl <lab> -am` builds it automatically. A task that changes `labs/test-support/` runs rows 2 to 4 with `-pl test-support,java-language,jvm,concurrency -am`, because every lab that uses it must still pass.

**Colima env (Docker runs in Colima on this machine).** Testcontainers looks at `/var/run/docker.sock`, which points at the removed Docker Desktop socket, so without help it reports "Could not find a valid Docker environment" and silently skips every `@Tag("docker")` test while the build still exits 0. Prefix rows 2, 3, 4 and 8 with `DOCKER_HOST=unix://$HOME/.colima/default/docker.sock TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock` whenever row 1 exits 0, and confirm in `target/surefire-reports` that the docker tests show `skipped="0"` (HOUSE-01, 2026-10-29).

**No-Docker variant rule.** Run row 1 once per session. If it exits non-zero, use row 3 instead of row 2 and row 8 with the extra flag everywhere. Tests tagged `@Tag("docker")` are then skipped, not passed: the LOG says "docker tests skipped", and any claim that only a Testcontainers test could verify goes to [UNVERIFIED](UNVERIFIED.md) with `needs: docker` plus a `VERIFY` task. The finish line requires one full run with Docker available (RUN.md §13).

**Extraction acceptance (E1 to E6), shared by every `EXTRACT-*` task.**
- E1: every page (PDF) or line range (Markdown) of the chunk is covered by at least one ledger row; pages with no interview content (cover, index, ad) get a row saying so.
- E2: every row has all columns of [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md); the question is in the guide's own words, never a copied passage (PDFs are third-party material).
- E3: before adding a row, all ledgers in `_meta/sources/` were searched for its dedup key (`grep -ri "<key>" java-backend-guide/_meta/sources/`); repeats carry `duplicate-of`.
- E4: each target module and section is a provisional SYLLABUS §1 / §4 module; topics missing from SYLLABUS are appended to [NEW-TOPICS](sources/NEW-TOPICS.md); errors spotted in the source go in the notes column.
- E5: idempotent: re-running rewrites only the rows whose ID starts with the chunk ID; `node java-backend-guide/labs/tools/check-links.mjs --planned java-backend-guide` exits 0.
- E6: STATE counts (EXTRACT done/47) and LOG line updated; no scratch files left.

## VERIFY tasks (RUN.md §4 priority 1)

Each resolves one row of [UNVERIFIED](UNVERIFIED.md) and one "Open items" entry of [VERSIONS](../VERSIONS.md). Generic acceptance (V1 to V3): V1: the claim is checked against the primary source named in the task and the VERSIONS.md cell or note is corrected, with the source URL and the date checked; V2: the "Open items" bullet is removed or rewritten to what remains unknown; V3: the UNVERIFIED row is set to `closed` with the evidence and the open count in STATE is reduced. Files touched by all: `VERSIONS.md`, `_meta/UNVERIFIED.md`, `_meta/STATE.md`, `_meta/TASKS.md`, `_meta/LOG.md` (`SOURCES.md` if a new URL is cited).

### VERIFY-01 · S
- Status: `done` · Deps: none · needs: none · UNVERIFIED row U01
- Claim: Redis: which release is the current stable (endoflife.date says 9.0.4, the GitHub "latest release" tag says 8.10.2) and the licence of 9.x.
- Inputs: [VERSIONS](../VERSIONS.md) (version table, "Open items"); Read the redis.io release notes / download page and the licence file of the 9.x tag at https://github.com/redis/redis; update the Redis row of the version table and the Redis open item.
- Acceptance: V1 to V3 (above); `node java-backend-guide/labs/tools/check-links.mjs --planned java-backend-guide` exits 0.
- Done by: S20261025-0744-claudecode (research: Sonnet subagent, read-only; edits and spot-check: claude-opus-5-5)

### VERIFY-02 · S
- Status: `done` · Deps: none · needs: none · UNVERIFIED row U02
- Claim: Spring Boot, Spring Framework and Spring Security support dates (OSS and commercial end dates) from spring.io instead of endoflife.date.
- Inputs: [VERSIONS](../VERSIONS.md) (version table, "Open items"); Read https://spring.io/projects/spring-boot#support and the Framework and Security support pages (try the project pages, the generations page, or the GitHub wiki Supported-Versions); update the three rows and the Support policies bullet.
- Acceptance: V1 to V3 (above); `node java-backend-guide/labs/tools/check-links.mjs --planned java-backend-guide` exits 0.
- Done by: S20261025-0744-claudecode (research: Sonnet subagent, read-only; edits and spot-check: claude-opus-5-5)

### VERIFY-03 · S
- Status: `done` · Deps: none · needs: none · UNVERIFIED row U03
- Claim: Oracle Java SE and Temurin support dates (premier and extended end dates for 17, 21, 25, 27) from vendor pages instead of endoflife.date.
- Inputs: [VERSIONS](../VERSIONS.md) (version table, "Open items"); The Oracle roadmap page returned HTTP 403 on 2026-10-25: try another route (Oracle's published roadmap PDF or table, Adoptium support page) and cite it; if still unreachable keep the endoflife.date source and say so in the cell.
- Acceptance: V1 to V3 (above); `node java-backend-guide/labs/tools/check-links.mjs --planned java-backend-guide` exits 0.
- Done by: S20261025-0744-claudecode (research: Sonnet subagent, read-only; edits and spot-check: claude-opus-5-5)

### VERIFY-04 · S
- Status: `done` · Deps: none · needs: none · UNVERIFIED row U04
- Claim: OpenTelemetry semantic conventions: metric-level stability for HTTP, database, messaging and RPC (only span pages and area READMEs were read).
- Inputs: [VERSIONS](../VERSIONS.md) (version table, "Open items"); Read the per-metric Stability column and page Status in docs/*/*-metrics.md at the semantic-conventions tag in VERSIONS.md (v1.44.0, or the newer tag if VERSIONS is updated); extend the OpenTelemetry feature notes.
- Acceptance: V1 to V3 (above); `node java-backend-guide/labs/tools/check-links.mjs --planned java-backend-guide` exits 0.
- Done by: S20261025-0744-claudecode (research: Sonnet subagent, read-only; edits and spot-check: claude-opus-5-5)

### VERIFY-05 · S
- Status: `done` · Deps: none · needs: none · UNVERIFIED row U05
- Claim: JDK 21 status of structured concurrency (JEP 453, preview) and scoped values (JEP 446, preview), currently from memory of the JEP lineage.
- Inputs: [VERSIONS](../VERSIONS.md) (version table, "Open items"); Read https://openjdk.org/jeps/453 and https://openjdk.org/jeps/446 (Status, Release fields) and the JDK 21 release page; replace the 'not re-read' cells of the concurrency JEP table.
- Acceptance: V1 to V3 (above); `node java-backend-guide/labs/tools/check-links.mjs --planned java-backend-guide` exits 0.
- Done by: S20261025-0744-claudecode (research: Sonnet subagent, read-only; edits and spot-check: claude-opus-5-5)

### VERIFY-06 · S
- Status: `done` · Deps: none · needs: docker (T1 is informational: if the Docker probe exits 0 this session, run it) · UNVERIFIED row U06
- Claim: Docker installed version (never captured: Docker is not installed or running now).
- Inputs: [VERSIONS](../VERSIONS.md) (version table, "Open items"); When the Docker probe exits 0: `docker version --format '{{.Server.Version}}'` and `docker info`; record the version and the date in the VERSIONS.md "Installed on this machine" section and drop the open item.
- Acceptance: V1 to V3 (above); `node java-backend-guide/labs/tools/check-links.mjs --planned java-backend-guide` exits 0.
- Done by: S20261029-0747-claudecode (claude-opus-5-5)

## HOUSE task gated on the Docker toolchain

### HOUSE-01 · S · re-run the Docker smoke tests
- Status: `done` · Deps: none · needs: docker (T1 is informational: if the Docker probe exits 0 this session, run it) · Files touched: `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`, and `_meta/modules/M17.md` only to drop `needs: docker` notes once PLAN-M17 exists
- Inputs: gate T1 in [GATES](GATES.md); the two smoke tests `labs/persistence/.../PostgresVersionSmokeTest` and `labs/spring-transactions/.../DataSourceSmokeTest` (class-level `@Tag("docker")`, image `postgres:18.6`).
- Acceptance: row 1 of Standard checks exits 0; `JAVA_HOME=$(/usr/libexec/java_home -v 25) mvn -q -f java-backend-guide/labs/pom.xml -pl persistence,spring-transactions -am verify` exits 0 and the surefire reports show both smoke tests run (not skipped); the LOG records the result, and STATE "Standing notes" drops the "Docker absent" line. If a test fails, record the failure and add a FIX task instead of editing labs in this task.
- Done by: S20261029-0747-claudecode (claude-opus-5-5)

## Phase A: pilot (module 17 `spring-transactions`)

### EXTRACT-architect-md-01 · M
- Status: `done` · Deps: none · needs: none · Phase A (pilot chunk, SYLLABUS §7)
- Files touched: `_meta/sources/architect-md.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `architect-md-01-`), `_meta/sources/NEW-TOPICS.md`
- Inputs: [INVENTORY](sources/INVENTORY.md) section `architect-md` (chunk `architect-md-01`, lines 1-153, text layer); source `../Architect-Level Production & Architect.md`, read with `sed -n '1,153p' "../Architect-Level Production & Architect.md"`; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: Title "Architect-Level Production & Architecture Study Plan"; Group A Transactions, Concurrency and Correctness: Q1 @Transactional failing without exception, Q2 ...
- Acceptance: E1 to E6 (above).
- Done by: S20261025-0744-claudecode (extraction: claude-sonnet-5-5 subagent; acceptance spot-check: claude-opus-5-5)

### EXTRACT-security-jpa-md-04 · M
- Status: `done` · Deps: none · needs: none · Phase A (pilot chunk, SYLLABUS §7)
- Files touched: `_meta/sources/security-jpa-md.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `security-jpa-md-04-`), `_meta/sources/NEW-TOPICS.md`
- Inputs: [INVENTORY](sources/INVENTORY.md) section `security-jpa-md` (chunk `security-jpa-md-04`, lines 1141-1361, text layer); source `../Backend Study Guide - Security, JPA, Design Patterns & Spring.md`, read with `sed -n '1141,1361p' "../Backend Study Guide - Security, JPA, Design Patterns & Spring.md"`; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: PART IV Spring Beans: 4.1 Bean Lifecycle, 4.2 Bean Scopes (mixing scopes), 4.3 Bean Specializations, 4.4 How Dependency Injection Resolves a Candidate (injection styles, ...
- Acceptance: E1 to E6 (above).
- Done by: S20261025-0744-claudecode (extraction: claude-sonnet-5-5 subagent; acceptance spot-check: claude-opus-5-5)

### EXTRACT-spring-data-jpa-pdf-02 · M
- Status: `done` · Deps: none · needs: none · Phase A (pilot chunk, SYLLABUS §7)
- Files touched: `_meta/sources/spring-data-jpa-pdf.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `spring-data-jpa-pdf-02-`), `_meta/sources/NEW-TOPICS.md`
- Inputs: [INVENTORY](sources/INVENTORY.md) section `spring-data-jpa-pdf` (chunk `spring-data-jpa-pdf-02`, p10-17, text layer); source `../SPRING DATA JPA Complete Interview Preparation Guide.pdf`, read with `pdftotext -f 10 -l 17 -layout "../SPRING DATA JPA Complete Interview Preparation Guide.pdf" -`; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: Section 5 Transactions, Section 6 Entity Lifecycle and Caching (L1/L2 cache), Section 7 Auditing, Section 8 Criteria API and Specifications, Section 9 Projections and ...
- Acceptance: E1 to E6 (above).
- Done by: S20261025-0744-claudecode (extraction: claude-sonnet-5-5 subagent; acceptance spot-check: claude-opus-5-5)

### PLAN-M17 · M
- Status: `done` · Deps: `EXTRACT-architect-md-01`, `EXTRACT-security-jpa-md-04`, `EXTRACT-spring-data-jpa-pdf-02` · needs: none for the plan itself; the lab smoke test is `needs: docker` while T1 is open
- Files touched: `_meta/modules/M17.md`, `modules/17-spring-transactions.md` (skeleton with `<!-- TASK: <ID> -->` regions, STYLE-GUIDE §2.4), `labs/spring-transactions/**` (extend the lab that P5 already created: `SpringTransactionsLabApplication` and `smoke/DataSourceSmokeTest` stay; add only the dependencies and Testcontainers images module 17 needs), `labs/pom.xml` only if the module list or dependencyManagement must change, `_meta/TASKS.md` (append SEC, QB, EX, CLOSE tasks), `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: RUN.md §9 (what PLAN must produce); SYLLABUS §1 row 17 and §4 module 17 checklist, §5 delegated topics; STYLE-GUIDE; [QUALITY-BAR](QUALITY-BAR.md); the three ledgers `architect-md.md`, `security-jpa-md.md`, `spring-data-jpa-pdf.md` (rows targeting 17); `labs/spring-transactions/`; the `### Q` headings of existing modules (none yet) and the Angular pilot plan `../../angular-fullstack-guide/_meta/modules/M17.md` as a shape reference only.
- Acceptance: the RUN.md §9 outputs 1 to 4; breadth gate (every SYLLABUS 17 checkbox and every ledger row targeting 17 has a section, a question or a recorded reason); the skeleton has every heading and anchor; Standard checks rows 3 (or 2 with Docker), 4, 5, 6 pass for `spring-transactions`; the smoke test outcome is recorded (`needs: docker` while T1 is open); SEC, QB, EX, CLOSE tasks appended with inputs, files, `needs:` and acceptance.
- Done by: S20261025-0744-claudecode (claude-opus-5-5, written in the main session)

### SEC / QB / EX / CLOSE for module 17 (placeholder)
`SEC-M17-nn`, `QB-M17-nn`, `EX-M17-nn` and `CLOSE-M17` do not exist yet: `PLAN-M17` appends them here, directly below this line, in this order. Do not write them by hand before PLAN-M17 is done.

Appended by PLAN-M17 (S20261025-0744-claudecode). Plan: [M17](modules/M17.md). Shared rules for every task below: write only inside the task's own `<!-- TASK: <ID> -->` region(s) of `modules/17-spring-transactions.md`, in one edit at the end; lab paths are under `labs/spring-transactions/src/{main,test}/java/dev/interview/springtransactions/` (main and test mirror each other); `SOURCES.md` under a "17 spring-transactions" heading for every new URL; `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md` for bookkeeping. A `needs: docker` task is not started without Docker (its acceptance needs R2 tests to run, not skip).

### SEC-M17-01 · M · §1 Local transactions on a JDBC connection
- Status: `done` · Deps: none · needs: docker
- Files touched: `modules/17-spring-transactions.md` (region `SEC-M17-01`), lab `m17/support/PostgresTestBase.java` (test), `src/test/resources/m17/schema.sql`, `m17/s01/**`, `SOURCES.md`
- Inputs: [M17](modules/M17.md) §1 (lab design) and §4 entry §1; STYLE-GUIDE §2.2, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md).
- Acceptance: the seven §2.2 subsections in order (gaps accepted only with a reason in the LOG line); every key claim in the plan entry verified by the named test or source, with basis tags; required callouts present; within the word budget of M17 §4; every test of the plan entry exists and passes; links to the questions that drill the section; Standard checks rows 2 (with Docker) or 3, 4, 5, 6 for `spring-transactions`.
- Done by: S20261029-0747-claudecode (claude-opus-5-5; writing and lab by the main session; Java review: java-reviewer subagent, PASS in round 3)

### SEC-M17-02 · M · §2 Spring's transaction abstraction
- Status: `done` · Deps: none · needs: none
- Files touched: `modules/17-spring-transactions.md` (region `SEC-M17-02`), lab `m17/support/RecordingTransactionManager.java` (test), `m17/s02/**`, `SOURCES.md`
- Inputs: [M17](modules/M17.md) §1 (lab design) and §4 entry §2; STYLE-GUIDE §2.2, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md).
- Acceptance: the seven §2.2 subsections in order (gaps accepted only with a reason in the LOG line); every key claim in the plan entry verified by the named test or source, with basis tags; required callouts present; within the word budget of M17 §4; every test of the plan entry exists and passes; links to the questions that drill the section; Standard checks rows 2 (with Docker) or 3, 4, 5, 6 for `spring-transactions`.
- Done by: S20261025-0757-claudecode, claude-opus-5-5

### SEC-M17-03 · M · §3 `@Transactional` through the proxy
- Status: `done` · Deps: SEC-M17-02 · needs: none
- Files touched: `modules/17-spring-transactions.md` (region `SEC-M17-03`), lab `m17/s03/**`, `SOURCES.md`
- Inputs: [M17](modules/M17.md) §1 (lab design) and §4 entry §3; STYLE-GUIDE §2.2, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md).
- Acceptance: the seven §2.2 subsections in order (gaps accepted only with a reason in the LOG line); every key claim in the plan entry verified by the named test or source, with basis tags; required callouts present; within the word budget of M17 §4; every test of the plan entry exists and passes; links to the questions that drill the section; Standard checks rows 2 (with Docker) or 3, 4, 5, 6 for `spring-transactions`.
- Done by: S20261025-0757-claudecode, claude-opus-5-5

### SEC-M17-04 · M · §4 When `@Transactional` silently does nothing
- Status: `done` · Deps: SEC-M17-02 · needs: none
- Files touched: `modules/17-spring-transactions.md` (region `SEC-M17-04`), lab `m17/s04/**`, `SOURCES.md`
- Inputs: [M17](modules/M17.md) §1 (lab design) and §4 entry §4; STYLE-GUIDE §2.2, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md).
- Acceptance: the seven §2.2 subsections in order (gaps accepted only with a reason in the LOG line); every key claim in the plan entry verified by the named test or source, with basis tags; required callouts present; within the word budget of M17 §4; every test of the plan entry exists and passes; links to the questions that drill the section; Standard checks rows 2 (with Docker) or 3, 4, 5, 6 for `spring-transactions`.
- Done by: S20261025-0757-claudecode, claude-opus-5-5

### SEC-M17-05 · M · §5 Rollback rules and rollback-only
- Status: `done` · Deps: SEC-M17-02 · needs: none
- Files touched: `modules/17-spring-transactions.md` (region `SEC-M17-05`), lab `m17/s05/**`, `SOURCES.md`
- Inputs: [M17](modules/M17.md) §1 (lab design) and §4 entry §5; STYLE-GUIDE §2.2, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md).
- Acceptance: the seven §2.2 subsections in order (gaps accepted only with a reason in the LOG line); every key claim in the plan entry verified by the named test or source, with basis tags; required callouts present; within the word budget of M17 §4; every test of the plan entry exists and passes; links to the questions that drill the section; Standard checks rows 2 (with Docker) or 3, 4, 5, 6 for `spring-transactions`.
- Done by: S20261025-0757-claudecode, claude-opus-5-5

### SEC-M17-06 · L · §6 Propagation
- Status: `done` · Deps: SEC-M17-01, SEC-M17-02 · needs: docker
- Files touched: `modules/17-spring-transactions.md` (region `SEC-M17-06`), lab `m17/s06/**`, `SOURCES.md`
- Inputs: [M17](modules/M17.md) §1 (lab design) and §4 entry §6; STYLE-GUIDE §2.2, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md).
- Acceptance: the seven §2.2 subsections in order (gaps accepted only with a reason in the LOG line); every key claim in the plan entry verified by the named test or source, with basis tags; required callouts present; within the word budget of M17 §4; every test of the plan entry exists and passes; links to the questions that drill the section; Standard checks rows 2 (with Docker) or 3, 4, 5, 6 for `spring-transactions`.
- Done by: S20261031-0828-claudecode (claude-opus-5-5; writing and lab by the main session, subagent writes blocked by the harness; plan: java-orchestrator; Java review: java-reviewer subagent, PASS in round 2)

### SEC-M17-07 · L · §7 Isolation levels and anomalies
- Status: `done` · Deps: SEC-M17-01 · needs: docker
- Files touched: `modules/17-spring-transactions.md` (region `SEC-M17-07`), lab `m17/s07/**`, `SOURCES.md`
- Inputs: [M17](modules/M17.md) §1 (lab design) and §4 entry §7; STYLE-GUIDE §2.2, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md).
- Acceptance: the seven §2.2 subsections in order (gaps accepted only with a reason in the LOG line); every key claim in the plan entry verified by the named test or source, with basis tags; required callouts present; within the word budget of M17 §4; every test of the plan entry exists and passes; links to the questions that drill the section; Standard checks rows 2 (with Docker) or 3, 4, 5, 6 for `spring-transactions`.
- Done by: S20261031-0847-claudecode (claude-opus-5-5; writing and lab by the main session, subagent writes blocked by the harness; plan: java-orchestrator (sonnet); Java review: java-reviewer subagent (sonnet), PASS round 1, two minor findings fixed)

### HOUSE-07 · S · s06 pool-deadlock test asserts permitted outcomes
- Status: `done` · Deps: none · needs: docker
- Found by SEC-M17-08 (S20261031-0858-claudecode): `PropagationPostgresTest.poolOfNWithNConcurrentRequiresNewCallersTimesOut` failed once (one caller succeeded at 0.52 s, the other got the pool timeout): after the first caller times out, its outer transaction rolls back and returns its connection, so a caller still waiting may take it. The test asserted one interleaving ("both fail"), against STYLE-GUIDE §7.5.
- Files touched: `labs/spring-transactions/src/test/java/dev/interview/springtransactions/m17/s06/PropagationPostgresTest.java`, `modules/17-spring-transactions.md` (region SEC-M17-06, the "Pool deadlock" bullet), `_meta/modules/M17.md` (§6 test name)
- Acceptance: at least one caller fails with the pool timeout, every failure is that timeout, every caller's elapsed time is within the bounds, audit rows equal successes; §6 prose matches and stays within its 1,100-word budget; Standard checks rows 2 (with Docker), 4, 5, 6 for `spring-transactions`.
- Done by: S20261031-0858-claudecode (claude-opus-5-5, main session)

### HOUSE-08 · S · R2 Spring test contexts never outlive their container
- Status: `done` · Deps: none · needs: docker
- Found by SEC-M17-08 (S20261031-0858-claudecode): the new `@SpringBootTest` class `s08/ReadOnlyJpaTest` received the context cached by `s06/JpaNestedPropagationTest`, whose per-class PostgreSQL container had stopped (`Connection to localhost:32806 refused`, 30 s Hikari timeout per test). Same cache key (same `@ServiceConnection` field in `PostgresTestBase`), new container per class.
- Files touched: `labs/spring-transactions/src/test/java/dev/interview/springtransactions/m17/support/PostgresTestBase.java` (`@DirtiesContext`, inherited)
- Acceptance: `ReadOnlyJpaTest` and `JpaNestedPropagationTest` pass in one run in either order; Standard checks rows 2 (with Docker), 4 for `spring-transactions`.
- Done by: S20261031-0858-claudecode (claude-opus-5-5, main session)

### SEC-M17-08 · M · §8 Read-only, timeouts and programmatic transactions
- Status: `done` · Deps: SEC-M17-01, SEC-M17-02 · needs: docker
- Files touched: `modules/17-spring-transactions.md` (region `SEC-M17-08`), lab `m17/s08/**`, `SOURCES.md`
- Inputs: [M17](modules/M17.md) §1 (lab design) and §4 entry §8; STYLE-GUIDE §2.2, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md).
- Acceptance: the seven §2.2 subsections in order (gaps accepted only with a reason in the LOG line); every key claim in the plan entry verified by the named test or source, with basis tags; required callouts present; within the word budget of M17 §4; every test of the plan entry exists and passes; links to the questions that drill the section; Standard checks rows 2 (with Docker) or 3, 4, 5, 6 for `spring-transactions`.
- Done by: S20261031-0858-claudecode (claude-opus-5-5; writing and lab by the main session, subagent writes blocked by the harness; plan: java-orchestrator (sonnet); Java review: java-reviewer subagent (sonnet), PASS round 1, three minor findings fixed)

### SEC-M17-09 · M · §9 Transactions and the JPA persistence context
- Status: `done` · Deps: SEC-M17-01 · needs: docker
- Files touched: `modules/17-spring-transactions.md` (region `SEC-M17-09`), lab `m17/s09/**`, `SOURCES.md`
- Inputs: [M17](modules/M17.md) §1 (lab design) and §4 entry §9; STYLE-GUIDE §2.2, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md).
- Acceptance: the seven §2.2 subsections in order (gaps accepted only with a reason in the LOG line); every key claim in the plan entry verified by the named test or source, with basis tags; required callouts present; within the word budget of M17 §4; every test of the plan entry exists and passes; links to the questions that drill the section; Standard checks rows 2 (with Docker) or 3, 4, 5, 6 for `spring-transactions`.
- Done by: S20261031-1620-claudecode (claude-opus-5-5 main session; java-orchestrator and java-reviewer on sonnet, reviewer PASS round 2)

### SEC-M17-10 · L · §10 Optimistic and pessimistic locking, retries and deadlocks
- Status: `done` · Deps: SEC-M17-01 · needs: docker
- Files touched: `modules/17-spring-transactions.md` (region `SEC-M17-10`), lab `m17/s10/**`, `SOURCES.md`
- Inputs: [M17](modules/M17.md) §1 (lab design) and §4 entry §10; STYLE-GUIDE §2.2, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md).
- Acceptance: the seven §2.2 subsections in order (gaps accepted only with a reason in the LOG line); every key claim in the plan entry verified by the named test or source, with basis tags; required callouts present; within the word budget of M17 §4; every test of the plan entry exists and passes; links to the questions that drill the section; Standard checks rows 2 (with Docker) or 3, 4, 5, 6 for `spring-transactions`.
- Done by: S20261031-1620-claudecode (claude-opus-5-5 main session; java-orchestrator and java-reviewer on sonnet, reviewer PASS round 1)

### SEC-M17-11 · M · §11 Side effects after commit: transaction-bound events
- Status: `done` · Deps: SEC-M17-02 · needs: none
- Files touched: `modules/17-spring-transactions.md` (region `SEC-M17-11`), lab `m17/s11/**`, `SOURCES.md`
- Inputs: [M17](modules/M17.md) §1 (lab design) and §4 entry §11; STYLE-GUIDE §2.2, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md).
- Acceptance: the seven §2.2 subsections in order (gaps accepted only with a reason in the LOG line); every key claim in the plan entry verified by the named test or source, with basis tags; required callouts present; within the word budget of M17 §4; every test of the plan entry exists and passes; links to the questions that drill the section; Standard checks rows 2 (with Docker) or 3, 4, 5, 6 for `spring-transactions`.
- Done by: S20261025-0757-claudecode, claude-opus-5-5

### SEC-M17-12 · M · §12 Transactions across threads
- Status: `done` · Deps: SEC-M17-02 · needs: none
- Files touched: `modules/17-spring-transactions.md` (region `SEC-M17-12`), lab `m17/s12/**`, `SOURCES.md`
- Inputs: [M17](modules/M17.md) §1 (lab design) and §4 entry §12; STYLE-GUIDE §2.2, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md).
- Acceptance: the seven §2.2 subsections in order (gaps accepted only with a reason in the LOG line); every key claim in the plan entry verified by the named test or source, with basis tags; required callouts present; within the word budget of M17 §4; every test of the plan entry exists and passes; links to the questions that drill the section; Standard checks rows 2 (with Docker) or 3, 4, 5, 6 for `spring-transactions`.
- Done by: S20261025-0757-claudecode, claude-opus-5-5

### SEC-M17-13 · M · §13 Long transactions in production
- Status: `done` · Deps: SEC-M17-01 · needs: docker
- Files touched: `modules/17-spring-transactions.md` (region `SEC-M17-13`), lab `m17/s13/**`, `SOURCES.md`
- Inputs: [M17](modules/M17.md) §1 (lab design) and §4 entry §13; STYLE-GUIDE §2.2, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md).
- Acceptance: the seven §2.2 subsections in order (gaps accepted only with a reason in the LOG line); every key claim in the plan entry verified by the named test or source, with basis tags; required callouts present; within the word budget of M17 §4; every test of the plan entry exists and passes; links to the questions that drill the section; Standard checks rows 2 (with Docker) or 3, 4, 5, 6 for `spring-transactions`.
- Done by: S20261031-1835-claudecode, claude-opus-5-5

### SEC-M17-14 · M · §14 Testing transactional code
- Status: `done` · Deps: SEC-M17-01, SEC-M17-11 · needs: docker
- Files touched: `modules/17-spring-transactions.md` (region `SEC-M17-14`), lab `m17/s14/**`, `SOURCES.md`
- Inputs: [M17](modules/M17.md) §1 (lab design) and §4 entry §14; STYLE-GUIDE §2.2, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md).
- Acceptance: the seven §2.2 subsections in order (gaps accepted only with a reason in the LOG line); every key claim in the plan entry verified by the named test or source, with basis tags; required callouts present; within the word budget of M17 §4; every test of the plan entry exists and passes; links to the questions that drill the section; Standard checks rows 2 (with Docker) or 3, 4, 5, 6 for `spring-transactions`.
- Done by: S20261031-1835-claudecode, claude-opus-5-5

### QB-M17-01 · M · Q17.01 to Q17.08
- Status: `done` · Deps: SEC-M17-01 to SEC-M17-05 · needs: docker (at least one Output question is asserted by a PostgreSQL test)
- Files touched: `modules/17-spring-transactions.md` (region `QB-M17-01`), lab `m17/outputs/**` (one class `Q17_mm` per Output or Bug hunt question and `Q17OutputsTest` methods for this chunk only), `SOURCES.md`
- Inputs: [M17](modules/M17.md) §5 rows Q17.01 to Q17.08 (types, ledger rows, verify route) and §3; STYLE-GUIDE §5, §7.3 to §7.5; QUALITY-BAR D; the sections each question drills.
- Acceptance: answer anatomy per STYLE-GUIDE §5.3 (QUALITY-BAR D1); each Output short answer asserted by a test whose `@DisplayName` starts with its ID (C2); Production scenario answers follow D9; `<!-- ledger: … -->` lines list the plan's rows; ≈250 prose words per question on average; Standard checks rows 2 (with Docker) or 3, 4, 5, 6 for `spring-transactions`.
- Done by: S20261031-2045-claudecode (claude-opus-5-5; java-orchestrator haiku, java-reviewer sonnet PASS round 2)

### QB-M17-02 · M · Q17.09 to Q17.16
- Status: `done` · Deps: SEC-M17-03 to SEC-M17-06, SEC-M17-08 · needs: docker (at least one Output question is asserted by a PostgreSQL test)
- Files touched: `modules/17-spring-transactions.md` (region `QB-M17-02`), lab `m17/outputs/**` (one class `Q17_mm` per Output or Bug hunt question and `Q17OutputsTest` methods for this chunk only), `SOURCES.md`
- Inputs: [M17](modules/M17.md) §5 rows Q17.09 to Q17.16 (types, ledger rows, verify route) and §3; STYLE-GUIDE §5, §7.3 to §7.5; QUALITY-BAR D; the sections each question drills.
- Acceptance: answer anatomy per STYLE-GUIDE §5.3 (QUALITY-BAR D1); each Output short answer asserted by a test whose `@DisplayName` starts with its ID (C2); Production scenario answers follow D9; `<!-- ledger: … -->` lines list the plan's rows; ≈250 prose words per question on average; Standard checks rows 2 (with Docker) or 3, 4, 5, 6 for `spring-transactions`.
- Done by: S20261101-0430-claudecode (claude-opus-5-5; main session wrote tests then code via shell (harness write guard); java-reviewer sonnet PASS round 1)

### QB-M17-03 · M · Q17.17 to Q17.24
- Status: `done` · Deps: SEC-M17-07 to SEC-M17-09 · needs: docker (at least one Output question is asserted by a PostgreSQL test)
- Files touched: `modules/17-spring-transactions.md` (region `QB-M17-03`), lab `m17/outputs/**` (one class `Q17_mm` per Output or Bug hunt question and `Q17OutputsTest` methods for this chunk only), `SOURCES.md`
- Inputs: [M17](modules/M17.md) §5 rows Q17.17 to Q17.24 (types, ledger rows, verify route) and §3; STYLE-GUIDE §5, §7.3 to §7.5; QUALITY-BAR D; the sections each question drills.
- Acceptance: answer anatomy per STYLE-GUIDE §5.3 (QUALITY-BAR D1); each Output short answer asserted by a test whose `@DisplayName` starts with its ID (C2); Production scenario answers follow D9; `<!-- ledger: … -->` lines list the plan's rows; ≈250 prose words per question on average; Standard checks rows 2 (with Docker) or 3, 4, 5, 6 for `spring-transactions`.
- Done by: S20261101-0430-claudecode (claude-opus-5-5; java-orchestrator haiku; main session wrote tests then code via shell (harness write guard); java-reviewer sonnet PASS round 1)

### QB-M17-04 · M · Q17.25 to Q17.32
- Status: `done` · Deps: SEC-M17-10 to SEC-M17-14 · needs: docker (at least one Output question is asserted by a PostgreSQL test)
- Files touched: `modules/17-spring-transactions.md` (region `QB-M17-04`), lab `m17/outputs/**` (one class `Q17_mm` per Output or Bug hunt question and `Q17OutputsTest` methods for this chunk only), `SOURCES.md`
- Inputs: [M17](modules/M17.md) §5 rows Q17.25 to Q17.32 (types, ledger rows, verify route) and §3; STYLE-GUIDE §5, §7.3 to §7.5; QUALITY-BAR D; the sections each question drills.
- Acceptance: answer anatomy per STYLE-GUIDE §5.3 (QUALITY-BAR D1); each Output short answer asserted by a test whose `@DisplayName` starts with its ID (C2); Production scenario answers follow D9; `<!-- ledger: … -->` lines list the plan's rows; ≈250 prose words per question on average; Standard checks rows 2 (with Docker) or 3, 4, 5, 6 for `spring-transactions`.
- Done by: S20261101-0956-claudecode (claude-opus-5-5; java-orchestrator haiku, java-reviewer sonnet PASS)

### EX-M17-01 · M · Exercise 17.1 Repair a silently non-transactional service
- Status: `done` · Deps: SEC-M17-04, SEC-M17-08 · needs: none
- Files touched: `modules/17-spring-transactions.md` (region `EX-M17-01`), lab `m17/ex1/**`, `SOURCES.md`
- Inputs: [M17](modules/M17.md) §6 row Ex17.1 (criteria); STYLE-GUIDE §8.1, §7.1; QUALITY-BAR E.
- Acceptance: STYLE-GUIDE §8.1 anatomy; every criterion of the plan row has a test `Ex17.1 · …` and every such test maps to a criterion (E2); solution follows §7.1 (≤ 4 injected dependencies, constructor injection, low complexity); ≈350 prose words; Standard checks rows 2 (with Docker) or 3, 4, 5, 6 for `spring-transactions`.
- Done by: S20261101-1019-claudecode (claude-opus-5-5; java-workflow: orchestrator haiku, review java-reviewer sonnet PASS)

### EX-M17-02 · M · Exercise 17.2 An audit trail that survives rollback without deadlocking the pool
- Status: `done` · Deps: SEC-M17-06, SEC-M17-13 · needs: docker
- Files touched: `modules/17-spring-transactions.md` (region `EX-M17-02`), lab `m17/ex2/**`, `SOURCES.md`
- Inputs: [M17](modules/M17.md) §6 row Ex17.2 (criteria); STYLE-GUIDE §8.1, §7.1; QUALITY-BAR E.
- Acceptance: STYLE-GUIDE §8.1 anatomy; every criterion of the plan row has a test `Ex17.2 · …` and every such test maps to a criterion (E2); solution follows §7.1 (≤ 4 injected dependencies, constructor injection, low complexity); ≈350 prose words; Standard checks rows 2 (with Docker) or 3, 4, 5, 6 for `spring-transactions`.
- Done by: S20261101-1103-claudecode (claude-opus-5-5; java-workflow: orchestrator haiku, review java-reviewer sonnet PASS)

### EX-M17-03 · M · Exercise 17.3 Reserve stock under concurrency
- Status: `done` · Deps: SEC-M17-07, SEC-M17-10 · needs: docker
- Files touched: `modules/17-spring-transactions.md` (region `EX-M17-03`), lab `m17/ex3/**`, `SOURCES.md`
- Inputs: [M17](modules/M17.md) §6 row Ex17.3 (criteria); STYLE-GUIDE §8.1, §7.1; QUALITY-BAR E.
- Acceptance: STYLE-GUIDE §8.1 anatomy; every criterion of the plan row has a test `Ex17.3 · …` and every such test maps to a criterion (E2); solution follows §7.1 (≤ 4 injected dependencies, constructor injection, low complexity); ≈350 prose words; Standard checks rows 2 (with Docker) or 3, 4, 5, 6 for `spring-transactions`.
- Done by: S20261101-1141-claudecode (claude-opus-5-5; java-workflow: orchestrator haiku, review java-reviewer sonnet PASS)

### EX-M17-04 · M · Exercise 17.4 Place an order idempotently and notify after commit
- Status: `done` · Deps: SEC-M17-11, SEC-M17-13, EX-M17-03 · needs: docker
- Files touched: `modules/17-spring-transactions.md` (region `EX-M17-04`), lab `m17/ex4/**`, `SOURCES.md`
- Inputs: [M17](modules/M17.md) §6 row Ex17.4 (criteria); STYLE-GUIDE §8.1, §7.1; QUALITY-BAR E.
- Acceptance: STYLE-GUIDE §8.1 anatomy; every criterion of the plan row has a test `Ex17.4 · …` and every such test maps to a criterion (E2); solution follows §7.1 (≤ 4 injected dependencies, constructor injection, low complexity); ≈350 prose words; Standard checks rows 2 (with Docker) or 3, 4, 5, 6 for `spring-transactions`.
- Done by: S20261101-1300-claudecode (claude-opus-5-5; java-workflow: java-orchestrator haiku, java-reviewer sonnet CHANGES_REQUIRED → PASS)

### CLOSE-M17 · M
- Status: `done` · Deps: every SEC-M17, QB-M17 and EX-M17 task · needs: docker (full lab run with Docker, QUALITY-BAR H1, H5)
- Files touched: `modules/17-spring-transactions.md` (the three `CLOSE-M17` regions: Summary, Check your understanding, Connections), `_meta/sources/{architect-md,security-jpa-md,spring-data-jpa-pdf}.md` (status `written` for the rows homed in M17 §3), `PROGRESS.md`, `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: the whole module; [M17](modules/M17.md); [QUALITY-BAR](QUALITY-BAR.md) (all items, the Measuring block); STYLE-GUIDE §2.3, §9.
- Acceptance: `grep -c 'TASK:' modules/17-spring-transactions.md` prints 0; every QUALITY-BAR item checked and recorded in the LOG line; Standard checks row 8 with Docker exits 0; rows 4, 5, 6 pass; ledger rows marked `written`; PROGRESS row 17 updated. Connections links `../angular-fullstack-guide/modules/30-e2e-and-testing-strategy.md` (rolling-back tests seen from the frontend).
- Done by: S20261101-1328-claudecode (claude-opus-5-5, written in the main session)

### REVIEW-M17 · L
- Status: `done` · Deps: `CLOSE-M17` (and every SEC, QB, EX task of module 17) · needs: none · independent per RUN.md §4 (a different session from every `Done by` of module 17, or a fresh read-only subagent that receives only the module path, QUALITY-BAR, STYLE-GUIDE and the module plan; prefer a different model)
- Files touched: `_meta/reviews/REVIEW-M17.md`, `_meta/TASKS.md` (append `FIX-M17-nn`), `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: `modules/17-spring-transactions.md`, `_meta/modules/M17.md`, [QUALITY-BAR](QUALITY-BAR.md), STYLE-GUIDE, `labs/spring-transactions/`
- Acceptance: every QUALITY-BAR item checked with evidence; findings listed with severity and turned into FIX tasks; `Done by` records which review route was used.
- **Gate G1:** when REVIEW-M17 (and its FIX tasks) are done, G1 ("Syllabus and pilot approved") blocks every `PLAN-Mxx` other than M17 until Jorge ticks it. EXTRACT, VERIFY, FIX and HOUSE tasks continue meanwhile.
- Done by: S20261101-1328-claudecode (route: fresh read-only subagent, general-purpose on sonnet, given only the module, M17, QUALITY-BAR, STYLE-GUIDE and the lab; review in `_meta/reviews/REVIEW-M17.md`, verdict CHANGES_REQUIRED, 5 MAJOR)

### FIX-M17-01 · S · Snippet kinds (REVIEW-M17 findings 1, 2)
- Status: `done` · Deps: REVIEW-M17 · needs: none
- Files touched: `modules/17-spring-transactions.md` (Ex17.1–17.4 starting-code blocks; Q17.07, Q17.29, Q17.32 blocks), `_meta/{TASKS,STATE,LOG}.md`
- Inputs: [REVIEW-M17](reviews/REVIEW-M17.md) findings 1–2; STYLE-GUIDE snippet kinds; the lab files named there.
- Acceptance: each of the 4 exercise starting-code blocks is an Excerpt (`// Excerpt of labs/…` first line, no `<sub>Source:`) whose lines are found in order in its file (or a Complete block equal to its file); Q17.07 and Q17.32 blocks carry `// Excerpt of …`; Q17.29's joined block is split or its editorial comment removed; every changed block re-checked by script; prose budget ≈ 0 words; Standard checks rows 5, 6.
- Done by: S20261101-1346-claudecode (claude-opus-5-5, main session)

### FIX-M17-02 · S · Practices and traps (REVIEW-M17 findings 3, 4, 5)
- Status: `done` · Deps: REVIEW-M17 · needs: none
- Files touched: `modules/17-spring-transactions.md` (:397 trap, :1084 practice, the 10 traps listed in finding 5), `SOURCES.md` if a new URL, `_meta/{TASKS,STATE,LOG}.md`
- Inputs: REVIEW-M17 findings 3–5; STYLE-GUIDE §4.2 markers; spring-tx 7.0.10 / reference docs for the 6.0 change.
- Acceptance: :397 states the cut-over with a §4.2 marker (`[Changed in Spring Framework 6.0: …]`) and a Src/Doc tag; :1084 has a "because" clause; each of the 10 traps gives why the myth exists in one clause; prose budget ≤ 110 words; rows 5, 6.
- Done by: S20261101-1346-claudecode (claude-opus-5-5, main session)

### FIX-M17-03 · S · Status markers (REVIEW-M17 finding 6)
- Status: `done` · Deps: REVIEW-M17 · needs: none
- Files touched: `modules/17-spring-transactions.md` (first mentions at :1208, :1210), `SOURCES.md` if a new URL, `_meta/{TASKS,STATE,LOG}.md`
- Inputs: REVIEW-M17 finding 6; spring-tx/spring-core 7.0.10 sources (`@Deprecated(since = …)` on `DeadlockLoserDataAccessException`, `CannotSerializeTransactionException`; `@since` of `org.springframework.core.retry.RetryTemplate` and `@Retryable`).
- Acceptance: the deprecation and "Added in" markers at first mention use the §4.2 forms with the versions read in the tagged sources (not from the review text), each with a Src tag; prose budget ≈ 10 words; rows 5, 6.
- Done by: S20261101-1346-claudecode (claude-opus-5-5, main session)

### FIX-M17-04 · S · Output short answers (REVIEW-M17 finding 7)
- Status: `done` · Deps: REVIEW-M17 · needs: none
- Files touched: `modules/17-spring-transactions.md` (Short answers of Q17.09, Q17.10, Q17.14, Q17.19, Q17.27), `_meta/{TASKS,STATE,LOG}.md`
- Inputs: REVIEW-M17 finding 7; each question's Full explanation and its existing test.
- Acceptance: each of the 5 Short answers adds one reasoning sentence consistent with its Full explanation and test (no new claim); prose budget ≤ 90 words; rows 5, 6.
- Done by: S20261101-1346-claudecode (claude-opus-5-5, main session)

### FIX-M17-05 · S · HikariCP version row and basis tags (REVIEW-M17 findings 8, 9)
- Status: `done` · Deps: REVIEW-M17 · needs: none
- Files touched: `VERSIONS.md` (HikariCP row, the version managed by Spring Boot 4.1.2), `modules/17-spring-transactions.md` (header :6 if needed, :1482, :1519, Q17.31 evidence), `SOURCES.md`, `_meta/{TASKS,STATE,LOG}.md`
- Inputs: REVIEW-M17 findings 8–9; the Spring Boot 4.1.2 BOM (HikariCP version); PostgreSQL 18 docs (vacuum and long transactions; behaviour of open transactions when a connection closes).
- Acceptance: VERSIONS.md has a HikariCP row verified against the Boot BOM; :1482 and :1519 carry Doc tags or are rephrased to what a tag supports; Q17.31's evidence names a concrete duplicate-finding query; prose budget ≤ 35 words; rows 5, 6.
- Done by: S20261101-1346-claudecode (claude-opus-5-5, main session)

### FIX-M17-06 · S · Ledger follow-up and nits (REVIEW-M17 findings 10, 11, NITs)
- Status: `done` · Deps: REVIEW-M17 · needs: none
- Files touched: `modules/17-spring-transactions.md` (Q17.31 follow-ups; `ledger:` lines at Q17.03, Q17.14; first-use definitions of SQLSTATE, Objenesis, dirty checking), `_meta/modules/M17.md` (line 5 cap → 23,000), `_meta/{TASKS,STATE,LOG}.md`
- Inputs: REVIEW-M17 findings 10–11 and the NITs; ledger row architect-md-01-12.
- Acceptance: Q17.31 has an answered follow-up "Why not disable retries?"; Q17.03 has a `ledger:` line with architect-md-01-07 (Q17.14 one only if a row is homed there); the three terms defined inline at first use; M17.md cap says 23,000; prose budget ≤ 33 words (all FIX tasks together must keep module 17 ≤ 23,000; 278 words remained after CLOSE); rows 5, 6.
- Done by: S20261101-1346-claudecode (claude-opus-5-5, main session)

## Phase B: remaining extraction, then SYLLABUS-REVISE

These may run while G1 is waiting. `needs: vision` chunks are skipped (left `todo`) by a harness without vision.

### EXTRACT-core-java-240-01 · M
- Status: `done` · Deps: none · needs: none · Phase B
- Files touched: `_meta/sources/core-java-240.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `core-java-240-01-`), `_meta/sources/NEW-TOPICS.md`
- Inputs: [INVENTORY](sources/INVENTORY.md) section `core-java-240` (chunk `core-java-240-01`, p1-10, text layer); source `../240-core-java-questions.pdf`, read with `pdftotext -f 1 -l 10 -layout "../240-core-java-questions.pdf" -`; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: Cover "240 Core Java Interview Questions"; Q1-35: static blocks, constructors, overriding vs overloading, super, abstract class vs interface, platform independence, JIT, ...
- Acceptance: E1 to E6 (above).
- Done by: S20261025-0757-claudecode, claude-sonnet-5-5 subagent (spot-checked by claude-opus-5-5 main)

### EXTRACT-core-java-240-02 · M
- Status: `done` · Deps: none · needs: none · Phase B
- Files touched: `_meta/sources/core-java-240.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `core-java-240-02-`), `_meta/sources/NEW-TOPICS.md`
- Inputs: [INVENTORY](sources/INVENTORY.md) section `core-java-240` (chunk `core-java-240-02`, p11-16, text layer); source `../240-core-java-questions.pdf`, read with `pdftotext -f 11 -l 16 -layout "../240-core-java-questions.pdf" -`; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: Q36-55: null, multiple classes per file, packages, identifiers, access modifiers (class, method, variable), final, abstract classes and methods, exception basics
- Acceptance: E1 to E6 (above).
- Done by: S20261025-0757-claudecode, claude-sonnet-5-5 subagent (spot-checked by claude-opus-5-5 main)

### EXTRACT-core-java-240-03 · M
- Status: `done` · Deps: none · needs: none · Phase B
- Files touched: `_meta/sources/core-java-240.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `core-java-240-03-`), `_meta/sources/NEW-TOPICS.md`
- Inputs: [INVENTORY](sources/INVENTORY.md) section `core-java-240` (chunk `core-java-240-03`, p17-22, text layer); source `../240-core-java-questions.pdf`, read with `pdftotext -f 17 -l 22 -layout "../240-core-java-questions.pdf" -`; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: Q56-81: exception handling (try/catch/finally, multi-catch, checked vs unchecked, throw/throws, user-defined, rethrow, nested try, Throwable, ClassNotFoundException vs ...
- Acceptance: E1 to E6 (above).
- Done by: S20261025-1507-claudecode, claude-sonnet-5-5 subagent (spot-checked by claude-opus-5-5 main)

### EXTRACT-core-java-240-04 · M
- Status: `done` · Deps: none · needs: none · Phase B
- Files touched: `_meta/sources/core-java-240.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `core-java-240-04-`), `_meta/sources/NEW-TOPICS.md`
- Inputs: [INVENTORY](sources/INVENTORY.md) section `core-java-240` (chunk `core-java-240-04`, p23-31, text layer); source `../240-core-java-questions.pdf`, read with `pdftotext -f 23 -l 31 -layout "../240-core-java-questions.pdf" -`; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: Q82-124: process vs thread, multitasking, creating threads (Runnable vs Thread), scheduler, restart/block, synchronization, class-level lock, priorities, yield, sleep, ...
- Acceptance: E1 to E6 (above).
- Done by: S20261025-1507-claudecode, claude-sonnet-5-5 subagent (spot-checked by claude-opus-5-5 main)

### EXTRACT-core-java-240-05 · M
- Status: `done` · Deps: none · needs: none · Phase B
- Files touched: `_meta/sources/core-java-240.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `core-java-240-05-`), `_meta/sources/NEW-TOPICS.md`
- Inputs: [INVENTORY](sources/INVENTORY.md) section `core-java-240` (chunk `core-java-240-05`, p32-39, text layer); source `../240-core-java-questions.pdf`, read with `pdftotext -f 32 -l 39 -layout "../240-core-java-questions.pdf" -`; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: Q125-163: IllegalMonitorStateException, thread groups, ThreadLocal, inner classes (member, static nested, local, anonymous), static members, overriding static methods, ...
- Acceptance: E1 to E6 (above).
- Done by: S20261025-1507-claudecode, claude-sonnet-5-5 subagent (spot-checked by claude-opus-5-5 main)

### EXTRACT-core-java-240-06 · M
- Status: `done` · Deps: none · needs: none · Phase B
- Files touched: `_meta/sources/core-java-240.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `core-java-240-06-`), `_meta/sources/NEW-TOPICS.md`
- Inputs: [INVENTORY](sources/INVENTORY.md) section `core-java-240` (chunk `core-java-240-06`, p40-45, text layer); source `../240-core-java-questions.pdf`, read with `pdftotext -f 40 -l 45 -layout "../240-core-java-questions.pdf" -`; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: Q164-194: type conversion, garbage collection, classpath, instance variable scope, static imports, interfaces, enums, field hiding, switch on strings, OOP concepts
- Acceptance: E1 to E6 (above).
- Done by: S20261025-1507-claudecode, claude-sonnet-5-5 subagent (spot-checked by claude-opus-5-5 main)

### EXTRACT-core-java-240-07 · M
- Status: `done` · Deps: none · needs: none · Phase B
- Files touched: `_meta/sources/core-java-240.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `core-java-240-07-`), `_meta/sources/NEW-TOPICS.md`
- Inputs: [INVENTORY](sources/INVENTORY.md) section `core-java-240` (chunk `core-java-240-07`, p46-54, text layer); source `../240-core-java-questions.pdf`, read with `pdftotext -f 46 -l 54 -layout "../240-core-java-questions.pdf" -`; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: Q195-211: Collection interface, List and implementations, Set and implementations
- Acceptance: E1 to E6 (above).
- Done by: S20261025-1507-claudecode, claude-sonnet-5-5 subagent (spot-checked by claude-opus-5-5 main)

### EXTRACT-core-java-240-08 · M
- Status: `done` · Deps: none · needs: none · Phase B
- Files touched: `_meta/sources/core-java-240.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `core-java-240-08-`), `_meta/sources/NEW-TOPICS.md`
- Inputs: [INVENTORY](sources/INVENTORY.md) section `core-java-240` (chunk `core-java-240-08`, p55-63, text layer); source `../240-core-java-questions.pdf`, read with `pdftotext -f 55 -l 63 -layout "../240-core-java-questions.pdf" -`; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: Q212-240: Map implementations (LinkedHashMap, Hashtable), fail-safe iterators, serialization and serialVersionUID, static overriding, private constructor; short closing ...
- Acceptance: E1 to E6 (above).
- Done by: S20261025-1507-claudecode, claude-sonnet-5-5 subagent (spot-checked by claude-opus-5-5 main)

### EXTRACT-architect-answers-pdf-01 · M
- Status: `done` · Deps: none · needs: none · Phase B
- Files touched: `_meta/sources/architect-answers-pdf.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `architect-answers-pdf-01-`), `_meta/sources/NEW-TOPICS.md`
- Inputs: [INVENTORY](sources/INVENTORY.md) section `architect-answers-pdf` (chunk `architect-answers-pdf-01`, p1-7, text layer); source `../Architect interview answers.pdf`, read with `pdftotext -f 1 -l 7 -layout "../Architect interview answers.pdf" -`; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: Part 1 Q1-7: multi-tenant data models, deadlock-reduction patterns, computed vs materialized views, data retention and archival, authentication/authorization across ...
- Acceptance: E1 to E6 (above); body text is Spanish; write the normalized questions in English.
- Done by: S20261025-0757-claudecode, claude-sonnet-5-5 subagent (spot-checked by claude-opus-5-5 main)

### EXTRACT-architect-answers-pdf-02 · M
- Status: `done` · Deps: none · needs: none · Phase B
- Files touched: `_meta/sources/architect-answers-pdf.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `architect-answers-pdf-02-`), `_meta/sources/NEW-TOPICS.md`
- Inputs: [INVENTORY](sources/INVENTORY.md) section `architect-answers-pdf` (chunk `architect-answers-pdf-02`, p8-14, text layer); source `../Architect interview answers.pdf`, read with `pdftotext -f 8 -l 14 -layout "../Architect interview answers.pdf" -`; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: Part 1 Q8-15: secret rotation and zero-trust, Q9 (duplicate of Q6, expanded), documenting architecture, OLTP vs OLAP, surviving database failover, write contention, ...
- Acceptance: E1 to E6 (above); body text is Spanish; write the normalized questions in English.
- Done by: S20261025-0757-claudecode, claude-sonnet-5-5 subagent (spot-checked by claude-opus-5-5 main)

### EXTRACT-architect-answers-pdf-03 · M
- Status: `done` · Deps: none · needs: none · Phase B
- Files touched: `_meta/sources/architect-answers-pdf.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `architect-answers-pdf-03-`), `_meta/sources/NEW-TOPICS.md`
- Inputs: [INVENTORY](sources/INVENTORY.md) section `architect-answers-pdf` (chunk `architect-answers-pdf-03`, p15-21, text layer); source `../Architect interview answers.pdf`, read with `pdftotext -f 15 -l 21 -layout "../Architect interview answers.pdf" -`; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: Part 1 Q16-23: Q17 avoiding single points of failure, eliminating shared state, rate limiting at API/service/infra levels, predictable horizontal scaling, multi-region ...
- Acceptance: E1 to E6 (above); body text is Spanish; write the normalized questions in English.
- Done by: S20261025-1507-claudecode, claude-sonnet-5-5 subagent (spot-checked by claude-opus-5-5 main)

### EXTRACT-architect-answers-pdf-04 · M
- Status: `done` · Deps: none · needs: none · Phase B
- Files touched: `_meta/sources/architect-answers-pdf.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `architect-answers-pdf-04-`), `_meta/sources/NEW-TOPICS.md`
- Inputs: [INVENTORY](sources/INVENTORY.md) section `architect-answers-pdf` (chunk `architect-answers-pdf-04`, p22-28, text layer); source `../Architect interview answers.pdf`, read with `pdftotext -f 22 -l 28 -layout "../Architect interview answers.pdf" -`; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: Part 2 Q1-7: Modulith vs monolith vs microservices, what Spring Modulith is, defining and detecting modules, module encapsulation, named interfaces, ...
- Acceptance: E1 to E6 (above); body text is Spanish; write the normalized questions in English.
- Done by: S20261025-1507-claudecode, claude-sonnet-5-5 subagent (spot-checked by claude-opus-5-5 main)

### EXTRACT-architect-answers-pdf-05 · M
- Status: `done` · Deps: none · needs: none · Phase B
- Files touched: `_meta/sources/architect-answers-pdf.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `architect-answers-pdf-05-`), `_meta/sources/NEW-TOPICS.md`
- Inputs: [INVENTORY](sources/INVENTORY.md) section `architect-answers-pdf` (chunk `architect-answers-pdf-05`, p29-35, text layer); source `../Architect interview answers.pdf`, read with `pdftotext -f 29 -l 35 -layout "../Architect interview answers.pdf" -`; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: Part 2 Q8-13: cyclic dependency detection, inter-module communication (calls vs domain events), @ApplicationModuleListener vs @EventListener, Event Publication Registry, ...
- Acceptance: E1 to E6 (above); body text is Spanish; write the normalized questions in English.
- Done by: S20261025-1507-claudecode, claude-sonnet-5-5 subagent (spot-checked by claude-opus-5-5 main)

### EXTRACT-architect-answers-pdf-06 · M
- Status: `done` · Deps: none · needs: none · Phase B
- Files touched: `_meta/sources/architect-answers-pdf.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `architect-answers-pdf-06-`), `_meta/sources/NEW-TOPICS.md`
- Inputs: [INVENTORY](sources/INVENTORY.md) section `architect-answers-pdf` (chunk `architect-answers-pdf-06`, p36-42, text layer); source `../Architect interview answers.pdf`, read with `pdftotext -f 36 -l 42 -layout "../Architect interview answers.pdf" -`; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: Part 2 Q14-20: C4 diagram and module documentation generation, observability with Micrometer/Actuator, migrating a legacy monolith to a modulith (strangler fig), ...
- Acceptance: E1 to E6 (above); body text is Spanish; write the normalized questions in English.
- Done by: S20261025-1507-claudecode, claude-sonnet-5-5 subagent (spot-checked by claude-opus-5-5 main)

### EXTRACT-core-java-pdf-01 · M
- Status: `done` · Deps: none · needs: none · Phase B
- Files touched: `_meta/sources/core-java-pdf.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `core-java-pdf-01-`), `_meta/sources/NEW-TOPICS.md`
- Inputs: [INVENTORY](sources/INVENTORY.md) section `core-java-pdf` (chunk `core-java-pdf-01`, p1-10, text layer); source `../Core Java.pdf`, read with `pdftotext -f 1 -l 10 -layout "../Core Java.pdf" -`; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: Q1-64: abstract class vs interface, checked/unchecked exceptions, user-defined exception, C++ vs Java, JAR, JNI, serialization, singleton, compilation unit, multiple ...
- Acceptance: E1 to E6 (above); desktop GUI (AWT/Swing/Applet) questions become rows "no interview content (out of scope: desktop GUI)" (SYLLABUS §9.10).
- Done by: S20261025-0757-claudecode, claude-sonnet-5-5 subagent (spot-checked by claude-opus-5-5 main)

### EXTRACT-core-java-pdf-02 · M
- Status: `done` · Deps: none · needs: none · Phase B
- Files touched: `_meta/sources/core-java-pdf.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `core-java-pdf-02-`), `_meta/sources/NEW-TOPICS.md`
- Inputs: [INVENTORY](sources/INVENTORY.md) section `core-java-pdf` (chunk `core-java-pdf-02`, p11-20, text layer); source `../Core Java.pdf`, read with `pdftotext -f 11 -l 20 -layout "../Core Java.pdf" -`; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: Q65-146: thread states, anonymous classes, primitive ranges, finalization, run() vs start, operators, Locale, wait/notify, static vs non-static, locks, casting, Map ...
- Acceptance: E1 to E6 (above); desktop GUI (AWT/Swing/Applet) questions become rows "no interview content (out of scope: desktop GUI)" (SYLLABUS §9.10).
- Done by: S20261025-0757-claudecode, claude-sonnet-5-5 subagent (spot-checked by claude-opus-5-5 main)

### EXTRACT-core-java-pdf-03 · M
- Status: `done` · Deps: none · needs: none · Phase B
- Files touched: `_meta/sources/core-java-pdf.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `core-java-pdf-03-`), `_meta/sources/NEW-TOPICS.md`
- Inputs: [INVENTORY](sources/INVENTORY.md) section `core-java-pdf` (chunk `core-java-pdf-03`, p21-30, text layer); source `../Core Java.pdf`, read with `pdftotext -f 21 -l 30 -layout "../Core Java.pdf" -`; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: Q147-219: default constructors, finally semantics, interrupt(), overloading and overriding restrictions, casting, main() signature, GC rules, I/O filter, Set, dead ...
- Acceptance: E1 to E6 (above); desktop GUI (AWT/Swing/Applet) questions become rows "no interview content (out of scope: desktop GUI)" (SYLLABUS §9.10).
- Done by: S20261025-1507-claudecode, claude-sonnet-5-5 subagent (spot-checked by claude-opus-5-5 main)

### EXTRACT-microservices-pdf-01 · M
- Status: `done` · Deps: none · needs: none · Phase B
- Files touched: `_meta/sources/microservices-pdf.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `microservices-pdf-01-`), `_meta/sources/NEW-TOPICS.md`
- Inputs: [INVENTORY](sources/INVENTORY.md) section `microservices-pdf` (chunk `microservices-pdf-01`, p1-8, text layer); source `../Microservice Architecture.pdf`, read with `pdftotext -f 1 -l 8 -layout "../Microservice Architecture.pdf" -`; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: Cover, Table of Content, 1 What are Microservices, 2 How do Microservices work (service registry/discovery), 4 Design Patterns for Microservices (incl. Circuit Breaker, ...
- Acceptance: E1 to E6 (above).
- Done by: S20261025-0757-claudecode, claude-sonnet-5-5 subagent (spot-checked by claude-opus-5-5 main)

### EXTRACT-microservices-pdf-02 · M
- Status: `done` · Deps: none · needs: none · Phase B
- Files touched: `_meta/sources/microservices-pdf.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `microservices-pdf-02-`), `_meta/sources/NEW-TOPICS.md`
- Inputs: [INVENTORY](sources/INVENTORY.md) section `microservices-pdf` (chunk `microservices-pdf-02`, p9-16, text layer); source `../Microservice Architecture.pdf`, read with `pdftotext -f 9 -l 16 -layout "../Microservice Architecture.pdf" -`; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: Bulkhead Pattern, 5 Anti-Patterns, 6 Real-World Example (Amazon e-commerce services), 7 Microservices vs Monolithic, 8 How to migrate from Monolithic, 9 SOA vs ...
- Acceptance: E1 to E6 (above).
- Done by: S20261025-0757-claudecode, claude-sonnet-5-5 subagent (spot-checked by claude-opus-5-5 main)

### EXTRACT-microservices-pdf-03 · M
- Status: `done` · Deps: none · needs: none · Phase B
- Files touched: `_meta/sources/microservices-pdf.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `microservices-pdf-03-`), `_meta/sources/NEW-TOPICS.md`
- Inputs: [INVENTORY](sources/INVENTORY.md) section `microservices-pdf` (chunk `microservices-pdf-03`, p17-22, text layer); source `../Microservice Architecture.pdf`, read with `pdftotext -f 17 -l 22 -layout "../Microservice Architecture.pdf" -`; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: 10 Benefits and Challenges, 11 Real-World Examples of Companies, 12 Roadmap to understand Microservices (intro, designing, advanced topics), closing page
- Acceptance: E1 to E6 (above).
- Done by: S20261025-1507-claudecode, claude-sonnet-5-5 subagent (spot-checked by claude-opus-5-5 main)

### EXTRACT-spring-data-jpa-pdf-01 · M
- Status: `done` · Deps: none · needs: none · Phase B
- Files touched: `_meta/sources/spring-data-jpa-pdf.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `spring-data-jpa-pdf-01-`), `_meta/sources/NEW-TOPICS.md`
- Inputs: [INVENTORY](sources/INVENTORY.md) section `spring-data-jpa-pdf` (chunk `spring-data-jpa-pdf-01`, p1-9, text layer); source `../SPRING DATA JPA Complete Interview Preparation Guide.pdf`, read with `pdftotext -f 1 -l 9 -layout "../SPRING DATA JPA Complete Interview Preparation Guide.pdf" -`; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: Cover, Table of Contents, Section 1 Introduction to Spring Data JPA, Section 2 JPA Entities and Annotations, Section 3 Entity Relationships (orphanRemoval), Section 4 ...
- Acceptance: E1 to E6 (above).
- Done by: S20261025-1507-claudecode (original extraction); S20261025-1603-codex, GPT-6 (source comparison, missing-topic recovery and acceptance checks)

### EXTRACT-spring-data-jpa-pdf-03 · M
- Status: `done` · Deps: none · needs: none · Phase B
- Files touched: `_meta/sources/spring-data-jpa-pdf.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `spring-data-jpa-pdf-03-`), `_meta/sources/NEW-TOPICS.md`
- Inputs: [INVENTORY](sources/INVENTORY.md) section `spring-data-jpa-pdf` (chunk `spring-data-jpa-pdf-03`, p18-22, text layer); source `../SPRING DATA JPA Complete Interview Preparation Guide.pdf`, read with `pdftotext -f 18 -l 22 -layout "../SPRING DATA JPA Complete Interview Preparation Guide.pdf" -`; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: Rest of Section 14 (soft deletes, @NamedQuery vs @Query, batch inserts, @PersistenceContext), Section 15 Scenario-Based Questions (multi-tenancy, full-text search, merge ...
- Acceptance: E1 to E6 (above).
- Done by: S20261025-1507-claudecode (original extraction); S20261025-1603-codex, GPT-6 (source comparison, missing-topic recovery and acceptance checks)

### EXTRACT-spring-pdf-01 · M
- Status: `done` · Deps: none · needs: vision · Phase B
- Files touched: `_meta/sources/spring-pdf.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `spring-pdf-01-`), `_meta/sources/NEW-TOPICS.md`, `_meta/sources/INVENTORY.md` (only the "Unreadable record" table, if needed)
- Inputs: [INVENTORY](sources/INVENTORY.md) section `spring-pdf` (chunk `spring-pdf-01`, p1-8, needs: vision); source `../Spring.pdf`, read with render pages 1-8 with `pdftoppm -r 100 -f 1 -l 8 -png "../Spring.pdf" <scratch>/p` into a scratch folder (deleted afterwards) and read the PNGs; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: Cover "Spring Boot Interview Questions", disclaimer, Q1-7 (Spring Boot in microservices, auto-configuration, actuator, starters, REST service, MySQL); Q4 and Q8 titles ...
- Acceptance: E1 to E6 (above); image-based pages; unreadable rule of RUN.md §10.2 applies (fewer than half of the pages yield a row after one vision attempt: record it under "Unreadable record" in INVENTORY and stop).
- Done by: S20261025-1507-claudecode (original extraction); S20261025-1603-codex, GPT-6 (source comparison, missing-topic recovery and acceptance checks)

### EXTRACT-spring-pdf-02 · M
- Status: `done` · Deps: none · needs: vision · Phase B
- Files touched: `_meta/sources/spring-pdf.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `spring-pdf-02-`), `_meta/sources/NEW-TOPICS.md`, `_meta/sources/INVENTORY.md` (only the "Unreadable record" table, if needed)
- Inputs: [INVENTORY](sources/INVENTORY.md) section `spring-pdf` (chunk `spring-pdf-02`, p9-16, needs: vision); source `../Spring.pdf`, read with render pages 9-16 with `pdftoppm -r 100 -f 9 -l 16 -png "../Spring.pdf" <scratch>/p` into a scratch folder (deleted afterwards) and read the PNGs; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: Q8/Q9 (exception handling code seen), Q10 custom Actuator endpoint, Q11-12 pagination and sorting, Q13 custom banner, Q14 (Kafka properties seen), Q15 scheduling, Q16 ...
- Acceptance: E1 to E6 (above); image-based pages; unreadable rule of RUN.md §10.2 applies (fewer than half of the pages yield a row after one vision attempt: record it under "Unreadable record" in INVENTORY and stop).
- Done by: S20261025-1507-claudecode (original extraction); S20261025-1603-codex, GPT-6 (source comparison, missing-topic recovery and acceptance checks)

### EXTRACT-spring-pdf-03 · M
- Status: `done` · Deps: none · needs: vision · Phase B
- Files touched: `_meta/sources/spring-pdf.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `spring-pdf-03-`), `_meta/sources/NEW-TOPICS.md`, `_meta/sources/INVENTORY.md` (only the "Unreadable record" table, if needed)
- Inputs: [INVENTORY](sources/INVENTORY.md) section `spring-pdf` (chunk `spring-pdf-03`, p17-24, needs: vision); source `../Spring.pdf`, read with render pages 17-24 with `pdftoppm -r 100 -f 17 -l 24 -png "../Spring.pdf" <scratch>/p` into a scratch folder (deleted afterwards) and read the PNGs; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: Q17 caching, Q18 (title unavailable without vision), Q19 i18n, Q20 Lombok integration, Q21 custom validator, closing promotional page "Why Bosscoder?"
- Acceptance: E1 to E6 (above); image-based pages; unreadable rule of RUN.md §10.2 applies (fewer than half of the pages yield a row after one vision attempt: record it under "Unreadable record" in INVENTORY and stop).
- Done by: S20261025-1507-claudecode (original extraction); S20261025-1603-codex, GPT-6 (source comparison, missing-topic recovery and acceptance checks)

### EXTRACT-system-design-pdf-01 · M
- Status: `done` · Deps: none · needs: none · Phase B
- Files touched: `_meta/sources/system-design-pdf.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `system-design-pdf-01-`), `_meta/sources/NEW-TOPICS.md`
- Inputs: [INVENTORY](sources/INVENTORY.md) section `system-design-pdf` (chunk `system-design-pdf-01`, p1-10, text layer (p1, p5 image-only)); source `../System Design Crash Course - Substack.pdf`, read with `pdftotext -f 1 -l 10 -layout "../System Design Crash Course - Substack.pdf" -`; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: Cover (image), Table of Contents, "System Design Crash Course", Master Template (p5 diagram), 1 Load Balancer, 2 Data Partitioning, 3 Sharding, 4 CAP Theorem
- Acceptance: E1 to E6 (above); p1 (cover) and p5 (diagram) are image-only; vision is optional for p5, otherwise record both as "no interview content / diagram only".
- Done by: S20261025-1507-claudecode, claude-sonnet-5-5 subagent (spot-checked by claude-opus-5-5 main)

### EXTRACT-system-design-pdf-02 · M
- Status: `done` · Deps: none · needs: none · Phase B
- Files touched: `_meta/sources/system-design-pdf.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `system-design-pdf-02-`), `_meta/sources/NEW-TOPICS.md`
- Inputs: [INVENTORY](sources/INVENTORY.md) section `system-design-pdf` (chunk `system-design-pdf-02`, p11-19, text layer); source `../System Design Crash Course - Substack.pdf`, read with `pdftotext -f 11 -l 19 -layout "../System Design Crash Course - Substack.pdf" -`; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: 5 CDN, 6 Message Queue, 7 Message Broker, 8 API, 9 Replication, 10 Microservices Architecture, 11 SQL vs NoSQL, Further Reading lists
- Acceptance: E1 to E6 (above).
- Done by: S20261025-1507-claudecode, claude-sonnet-5-5 subagent (spot-checked by claude-opus-5-5 main)

### EXTRACT-system-design-pdf-03 · M
- Status: `done` · Deps: none · needs: none · Phase B
- Files touched: `_meta/sources/system-design-pdf.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `system-design-pdf-03-`), `_meta/sources/NEW-TOPICS.md`
- Inputs: [INVENTORY](sources/INVENTORY.md) section `system-design-pdf` (chunk `system-design-pdf-03`, p20-27, text layer); source `../System Design Crash Course - Substack.pdf`, read with `pdftotext -f 20 -l 27 -layout "../System Design Crash Course - Substack.pdf" -`; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: 12 Scalability (horizontal vs vertical), 13 Rate Limiting, 14 Reliability, 15 Availability, 16 Caching (eviction), 17 Latency vs Throughput
- Acceptance: E1 to E6 (above).
- Done by: S20261025-1507-claudecode, claude-sonnet-5-5 subagent (spot-checked by claude-opus-5-5 main)

### EXTRACT-system-design-pdf-04 · M
- Status: `done` · Deps: none · needs: none · Phase B
- Files touched: `_meta/sources/system-design-pdf.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `system-design-pdf-04-`), `_meta/sources/NEW-TOPICS.md`
- Inputs: [INVENTORY](sources/INVENTORY.md) section `system-design-pdf` (chunk `system-design-pdf-04`, p28-32, text layer); source `../System Design Crash Course - Substack.pdf`, read with `pdftotext -f 28 -l 32 -layout "../System Design Crash Course - Substack.pdf" -`; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: 18 Forward Proxy vs Reverse Proxy, 19 DNS, 20 Long Polling vs WebSockets, API gateway vs load balancer, FAQs (Q: horizontal vs vertical scaling)
- Acceptance: E1 to E6 (above).
- Done by: S20261025-1507-claudecode, claude-sonnet-5-5 subagent (spot-checked by claude-opus-5-5 main)

### EXTRACT-architect-md-02 · M
- Status: `done` · Deps: none · needs: none · Phase B
- Files touched: `_meta/sources/architect-md.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `architect-md-02-`), `_meta/sources/NEW-TOPICS.md`
- Inputs: [INVENTORY](sources/INVENTORY.md) section `architect-md` (chunk `architect-md-02`, lines 154-257, text layer); source `../Architect-Level Production & Architect.md`, read with `sed -n '154,257p' "../Architect-Level Production & Architect.md"`; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: Group B Saturation, Pools and Threading: Q4 HikariCP exhausted, Q3 collapse at 10,000 users, Q10 slow downstream, Q20 @Async blocking
- Acceptance: E1 to E6 (above).
- Done by: S20261025-1507-claudecode, claude-sonnet-5-5 subagent (spot-checked by claude-opus-5-5 main)

### EXTRACT-architect-md-03 · M
- Status: `done` · Deps: none · needs: none · Phase B
- Files touched: `_meta/sources/architect-md.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `architect-md-03-`), `_meta/sources/NEW-TOPICS.md`
- Inputs: [INVENTORY](sources/INVENTORY.md) section `architect-md` (chunk `architect-md-03`, lines 258-310, text layer); source `../Architect-Level Production & Architect.md`, read with `sed -n '258,310p' "../Architect-Level Production & Architect.md"`; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: Group C Availability and Deploys: Q6 health checks pass but 503s, Q12 zero-downtime breaking schema change
- Acceptance: E1 to E6 (above).
- Done by: S20261025-1507-claudecode, claude-sonnet-5-5 subagent (spot-checked by claude-opus-5-5 main)

### EXTRACT-architect-md-04 · M
- Status: `done` · Deps: none · needs: none · Phase B
- Files touched: `_meta/sources/architect-md.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `architect-md-04-`), `_meta/sources/NEW-TOPICS.md`
- Inputs: [INVENTORY](sources/INVENTORY.md) section `architect-md` (chunk `architect-md-04`, lines 311-383, text layer); source `../Architect-Level Production & Architect.md`, read with `sed -n '311,383p' "../Architect-Level Production & Architect.md"`; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: Group D JVM and Memory: Q11 GC latency spikes, Q13 multi-day memory leak, Q15 peak-hour OOM
- Acceptance: E1 to E6 (above).
- Done by: S20261025-1507-claudecode, claude-sonnet-5-5 subagent (spot-checked by claude-opus-5-5 main)

### EXTRACT-architect-md-05 · M
- Status: `done` · Deps: none · needs: none · Phase B
- Files touched: `_meta/sources/architect-md.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `architect-md-05-`), `_meta/sources/NEW-TOPICS.md`
- Inputs: [INVENTORY](sources/INVENTORY.md) section `architect-md` (chunk `architect-md-05`, lines 384-463, text layer); source `../Architect-Level Production & Architect.md`, read with `sed -n '384,463p' "../Architect-Level Production & Architect.md"`; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: Group E Observability: Q9 cache hit ratio drop, Q14 intermittent failures without exceptions, Q17 distributed tracing
- Acceptance: E1 to E6 (above).
- Done by: S20261025-1507-claudecode, claude-sonnet-5-5 subagent (spot-checked by claude-opus-5-5 main)

### EXTRACT-architect-md-06 · M
- Status: `done` · Deps: none · needs: none · Phase B
- Files touched: `_meta/sources/architect-md.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `architect-md-06-`), `_meta/sources/NEW-TOPICS.md`
- Inputs: [INVENTORY](sources/INVENTORY.md) section `architect-md` (chunk `architect-md-06`, lines 464-515, text layer); source `../Architect-Level Production & Architect.md`, read with `sed -n '464,515p' "../Architect-Level Production & Architect.md"`; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: Group F Write Amplification and Rate Control: Q18 DB write surge, Q19 rate limiter for burst traffic
- Acceptance: E1 to E6 (above).
- Done by: S20261025-1507-claudecode, claude-sonnet-5-5 subagent (spot-checked by claude-opus-5-5 main)

### EXTRACT-architect-md-07 · M
- Status: `done` · Deps: none · needs: none · Phase B
- Files touched: `_meta/sources/architect-md.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `architect-md-07-`), `_meta/sources/NEW-TOPICS.md`
- Inputs: [INVENTORY](sources/INVENTORY.md) section `architect-md` (chunk `architect-md-07`, lines 516-675, text layer); source `../Architect-Level Production & Architect.md`, read with `sed -n '516,675p' "../Architect-Level Production & Architect.md"`; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: Group G Service-to-Service Communication and Resilience: Q21 how microservices communicate, Q22 REST vs broker, Q23 failing Service B, Q24 circuit breaker/retry/timeout, ...
- Acceptance: E1 to E6 (above).
- Done by: S20261025-1507-claudecode, claude-sonnet-5-5 subagent (spot-checked by claude-opus-5-5 main)

### EXTRACT-architect-md-08 · M
- Status: `done` · Deps: none · needs: none · Phase B
- Files touched: `_meta/sources/architect-md.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `architect-md-08-`), `_meta/sources/NEW-TOPICS.md`
- Inputs: [INVENTORY](sources/INVENTORY.md) section `architect-md` (chunk `architect-md-08`, lines 676-821, text layer); source `../Architect-Level Production & Architect.md`, read with `sed -n '676,821p' "../Architect-Level Production & Architect.md"`; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: Group H Delivery: Q27 Spring Boot container image, Q28 Kubernetes probes/resources/rollout, Q29 delivery pipeline, Q30 failing deploy
- Acceptance: E1 to E6 (above).
- Done by: S20261025-1507-claudecode, claude-sonnet-5-5 subagent (spot-checked by claude-opus-5-5 main)

### EXTRACT-architect-md-09 · M
- Status: `done` · Deps: none · needs: none · Phase B
- Files touched: `_meta/sources/architect-md.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `architect-md-09-`), `_meta/sources/NEW-TOPICS.md`
- Inputs: [INVENTORY](sources/INVENTORY.md) section `architect-md` (chunk `architect-md-09`, lines 822-846, text layer); source `../Architect-Level Production & Architect.md`, read with `sed -n '822,846p' "../Architect-Level Production & Architect.md"`; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: Appendix Cross-Cutting Mental Models to Internalize; How to drill this for interview readiness
- Acceptance: E1 to E6 (above); appendix and drill section: mostly cross-cutting mental models; record as rows only where a question or topic exists.
- Done by: S20261025-1507-claudecode, claude-sonnet-5-5 subagent (spot-checked by claude-opus-5-5 main)

### EXTRACT-data-storage-md-01 · M
- Status: `done` · Deps: none · needs: none · Phase B
- Files touched: `_meta/sources/data-storage-md.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `data-storage-md-01-`), `_meta/sources/NEW-TOPICS.md`
- Inputs: [INVENTORY](sources/INVENTORY.md) section `data-storage-md` (chunk `data-storage-md-01`, lines 1-319, text layer); source `../Backend Interview Study Guide - Data storage, behavioral & concurrency.md`, read with `sed -n '1,319p' "../Backend Interview Study Guide - Data storage, behavioral & concurrency.md"`; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: Title and "How to use this"; SESSION 1 The Tested Core: 1 Concurrency and the Java Memory Model (1.1-1.16: thread pool sizing, synchronized/volatile, HashMap races, ...
- Acceptance: E1 to E6 (above).
- Done by: S20261025-1507-claudecode (original extraction); S20261025-1603-codex, GPT-6 (source comparison, missing-topic recovery and acceptance checks)

### EXTRACT-data-storage-md-02 · M
- Status: `done` · Deps: none · needs: none · Phase B
- Files touched: `_meta/sources/data-storage-md.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `data-storage-md-02-`), `_meta/sources/NEW-TOPICS.md`
- Inputs: [INVENTORY](sources/INVENTORY.md) section `data-storage-md` (chunk `data-storage-md-02`, lines 320-528, text layer); source `../Backend Interview Study Guide - Data storage, behavioral & concurrency.md`, read with `sed -n '320,528p' "../Backend Interview Study Guide - Data storage, behavioral & concurrency.md"`; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: SESSION 2 The Differentiators: 5 Networking and protocols (5.1-5.4), 6 Observability and production operations (6.1-6.5), 7 System design (7.1-7.4), 8 AI-assisted ...
- Acceptance: E1 to E6 (above).
- Done by: S20261025-1507-claudecode (original extraction); S20261025-1603-codex, GPT-6 (source comparison, missing-topic recovery and acceptance checks)

### EXTRACT-security-jpa-md-01 · M
- Status: `done` · Deps: none · needs: none · Phase B
- Files touched: `_meta/sources/security-jpa-md.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `security-jpa-md-01-`), `_meta/sources/NEW-TOPICS.md`
- Inputs: [INVENTORY](sources/INVENTORY.md) section `security-jpa-md` (chunk `security-jpa-md-01`, lines 1-74, text layer); source `../Backend Study Guide - Security, JPA, Design Patterns & Spring.md`, read with `sed -n '1,74p' "../Backend Study Guide - Security, JPA, Design Patterns & Spring.md"`; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: Title, Corrections and Assumptions; PART I Web Application Security (OWASP): 1.1 What OWASP is, 1.2 OWASP Top 10 2021 edition, key terms, Part I summary
- Acceptance: E1 to E6 (above).
- Done by: S20261025-1507-claudecode, claude-sonnet-5-5 subagent (spot-checked by claude-opus-5-5 main)

### EXTRACT-security-jpa-md-02 · M
- Status: `done` · Deps: none · needs: none · Phase B
- Files touched: `_meta/sources/security-jpa-md.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `security-jpa-md-02-`), `_meta/sources/NEW-TOPICS.md`
- Inputs: [INVENTORY](sources/INVENTORY.md) section `security-jpa-md` (chunk `security-jpa-md-02`, lines 75-320, text layer); source `../Backend Study Guide - Security, JPA, Design Patterns & Spring.md`, read with `sed -n '75,320p' "../Backend Study Guide - Security, JPA, Design Patterns & Spring.md"`; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: PART II Data Access with JPA: 2.1 Entity Relationship Annotations, 2.2 Query Methods (keyword reference table), 2.3 Specifications, 2.4 The N+1 Query Problem (how it ...
- Acceptance: E1 to E6 (above).
- Done by: S20261025-1507-claudecode, claude-sonnet-5-5 subagent (spot-checked by claude-opus-5-5 main)

### EXTRACT-security-jpa-md-03 · M
- Status: `done` · Deps: none · needs: none · Phase B
- Files touched: `_meta/sources/security-jpa-md.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `security-jpa-md-03-`), `_meta/sources/NEW-TOPICS.md`
- Inputs: [INVENTORY](sources/INVENTORY.md) section `security-jpa-md` (chunk `security-jpa-md-03`, lines 321-1140, text layer); source `../Backend Study Guide - Security, JPA, Design Patterns & Spring.md`, read with `sed -n '321,1140p' "../Backend Study Guide - Security, JPA, Design Patterns & Spring.md"`; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: PART III Design Patterns: 3.1 Creational (Singleton, Factory, Abstract Factory, Builder, Prototype), 3.2 Structural (Adapter, Composite, Proxy, Flyweight, Facade, ...
- Acceptance: E1 to E6 (above).
- Done by: S20261025-1507-claudecode, claude-sonnet-5-5 subagent (spot-checked by claude-opus-5-5 main)

### EXTRACT-security-jpa-md-05 · M
- Status: `done` · Deps: none · needs: none · Phase B
- Files touched: `_meta/sources/security-jpa-md.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `security-jpa-md-05-`), `_meta/sources/NEW-TOPICS.md`
- Inputs: [INVENTORY](sources/INVENTORY.md) section `security-jpa-md` (chunk `security-jpa-md-05`, lines 1362-1478, text layer); source `../Backend Study Guide - Security, JPA, Design Patterns & Spring.md`, read with `sed -n '1362,1478p' "../Backend Study Guide - Security, JPA, Design Patterns & Spring.md"`; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: PART V Spring and Spring Boot Annotations: 5.1 Spring Framework annotations, 5.2 Spring Boot annotations, 5.3 What happens when @SpringBootApplication runs (startup ...
- Acceptance: E1 to E6 (above).
- Done by: S20261025-1507-claudecode, claude-sonnet-5-5 subagent (spot-checked by claude-opus-5-5 main)

### EXTRACT-honeywell-optum-md-01 · M
- Status: `done` · Deps: none · needs: none · Phase B
- Files touched: `_meta/sources/honeywell-optum-md.md` (created from [LEDGER-TEMPLATE](sources/LEDGER-TEMPLATE.md) if absent; rewrite only the rows whose ID starts with `honeywell-optum-md-01-`), `_meta/sources/NEW-TOPICS.md`
- Inputs: [INVENTORY](sources/INVENTORY.md) section `honeywell-optum-md` (chunk `honeywell-optum-md-01`, lines 1-140, text layer); source `../Java Backend Interview Guide - Honeywell, Optum & Production Scenarios.md`, read with `sed -n '1,140p' "../Java Backend Interview Guide - Honeywell, Optum & Production Scenarios.md"`; the other ledgers in `_meta/sources/` (for `duplicate-of`); SYLLABUS §1 and §4 (target modules). Heading signal: Title; Table of contents (12 sections); Coverage table
- Acceptance: E1 to E6 (above); the file holds only a TOC and coverage table: rows come from that table (Jorge question G1 #4: full text may exist elsewhere).
- Done by: S20261025-1507-claudecode, claude-sonnet-5-5 subagent (spot-checked by claude-opus-5-5 main)

### SYLLABUS-REVISE · L
- Status: `done` · Deps: all 47 `EXTRACT-*` tasks `done`, or the chunk recorded unreadable in INVENTORY · needs: none · gate: none
- Files touched: `SYLLABUS.md`, `_meta/sources/*.md` (final targets), `_meta/sources/NEW-TOPICS.md`, `_meta/sources/INVENTORY.md`, `PROGRESS.md`, `_meta/ROADMAP.md`, `_meta/TASKS.md` (extra DELETE tasks), `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: every ledger and NEW-TOPICS; SYLLABUS §1, §4, §8, §9, §10; RUN.md §10.2
- Acceptance: new topics and modules added append-only (no slug renamed or renumbered); every ledger row mapped to a final target; the §8 size projection re-run; MOVE and DELETE tasks queued per source; ROADMAP Phase C and PROGRESS rows updated for any new module; `node java-backend-guide/labs/tools/check-links.mjs --planned java-backend-guide` and `node java-backend-guide/labs/tools/module-stats.mjs` exit 0.
- Done by: S20261028-0812-antigravity (Gemini 3.8 Flash)

## Phase C: remaining modules (ROADMAP Phase C order)

### PLAN-M01 · M
- Status: `done` · Deps: G1 (ticked) · needs: none
- Files touched: `_meta/modules/M01.md`, `modules/01-java-oop-fundamentals.md` (skeleton with `<!-- TASK: <ID> -->` regions, STYLE-GUIDE §2.4), `labs/java-language/**` (package `dev.interview.javalanguage.m01`: one smoke test; the P5 `HelloOutput` smoke stays), `_meta/TASKS.md` (append SEC, QB, EX, CLOSE tasks), `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: RUN.md §9; SYLLABUS §1 row 01, §4 module 01 checklist, §5, §9; STYLE-GUIDE; [QUALITY-BAR](QUALITY-BAR.md); ledger rows targeting 01 (mainly `core-java-240.md`, `core-java-pdf.md`, `honeywell-optum-md.md`, `system-design-pdf.md`); `labs/java-language/`; the `### Q` headings of module 17; [M17](modules/M17.md) as a shape reference.
- Acceptance: the RUN.md §9 outputs 1 to 4; breadth gate (every SYLLABUS 01 checkbox and every ledger row targeting 01 has a section, a question or a recorded reason); the skeleton has every heading and anchor; Standard checks rows 3 (no Docker needed), 4, 5, 6 pass for `java-language`; SEC, QB, EX, CLOSE tasks appended with inputs, files, `needs:` and acceptance.
- Done by: S20261101-2100-claudecode (claude-opus-5-5, main session; smoke test reviewed by java-reviewer subagent, PASS in round 2)


Appended by PLAN-M01 (S20261101-2100-claudecode). Plan: [M01](modules/M01.md). Shared rules for every task below: write only inside the task's own `<!-- TASK: <ID> -->` region(s) of `modules/01-java-oop-fundamentals.md`, in one edit at the end; lab paths are under `labs/java-language/src/{main,test}/java/dev/interview/javalanguage/m01/` (main and test mirror each other); `SOURCES.md` under a "01 java-oop-fundamentals" heading for every new URL; `VERSIONS.md` only to add a Java feature-status row the task verified (JEP 512, 513, 395…); `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md` for bookkeeping. No task needs Docker or vision. Java 25 final features only (no `--enable-preview`).

### SEC-M01-01 · M · §1 How Java runs
- Status: `done` · Deps: none · needs: none
- Files touched: `modules/01-java-oop-fundamentals.md` (region `SEC-M01-01`), lab `m01/s01/**` (main and test). Creates `m01/support/InMemoryCompiler.java` (test). `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M01](modules/M01.md) §1 (lab design) and §4 entry §1; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §1 (M01 §3) and their Notes (source errors become traps).
- Acceptance: the §2.2 subsections in order (the skeleton already omits Failure modes where M01 §4 skips it; any other gap only with a reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present; within the word budget of M01 §4; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3 (no Docker in this module), 4, 5, 6 for `java-language`.
- Done by: S20261101-2100-claudecode (claude-opus-5-5; writing and lab by the main session through the shell, java-workflow plan by java-orchestrator; Java review: java-reviewer subagent, PASS in round 2)

### SEC-M01-02 · M · §2 Primitive types, conversions and overflow
- Status: `done` · Deps: SEC-M01-01 · needs: none
- Files touched: `modules/01-java-oop-fundamentals.md` (region `SEC-M01-02`), lab `m01/s02/**` (main and test). Creates `m01/support/OutputCapture.java` (test). `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M01](modules/M01.md) §1 (lab design) and §4 entry §2; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §2 (M01 §3) and their Notes (source errors become traps).
- Acceptance: the §2.2 subsections in order (the skeleton already omits Failure modes where M01 §4 skips it; any other gap only with a reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present; within the word budget of M01 §4; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3 (no Docker in this module), 4, 5, 6 for `java-language`.
- Done by: S20261101-2136-claudecode (claude-opus-5-5; writing and lab by the main session through the shell, java-workflow plan by java-orchestrator (haiku); Java review: java-reviewer subagent (sonnet), PASS with 4 MINOR, 2 fixed)

### SEC-M01-03 · M · §3 Lexical structure, operators and control flow
- Status: `done` · Deps: SEC-M01-01, SEC-M01-02 · needs: none
- Files touched: `modules/01-java-oop-fundamentals.md` (region `SEC-M01-03`), lab `m01/s03/**` (main and test). `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M01](modules/M01.md) §1 (lab design) and §4 entry §3; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §3 (M01 §3) and their Notes (source errors become traps).
- Acceptance: the §2.2 subsections in order (the skeleton already omits Failure modes where M01 §4 skips it; any other gap only with a reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present; within the word budget of M01 §4; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3 (no Docker in this module), 4, 5, 6 for `java-language`.
- Done by: S20261102-1136-claudecode (claude-opus-5-5; writing and lab by the main session; java-orchestrator haiku, java-reviewer sonnet: CHANGES_REQUIRED then PASS in round 2)

### SEC-M01-04 · M · §4 Classes, objects, references and pass-by-value
- Status: `done` · Deps: SEC-M01-01, SEC-M01-02 · needs: none
- Files touched: `modules/01-java-oop-fundamentals.md` (region `SEC-M01-04`), lab `m01/s04/**` (main and test). `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M01](modules/M01.md) §1 (lab design) and §4 entry §4; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §4 (M01 §3) and their Notes (source errors become traps).
- Acceptance: the §2.2 subsections in order (the skeleton already omits Failure modes where M01 §4 skips it; any other gap only with a reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present; within the word budget of M01 §4; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3 (no Docker in this module), 4, 5, 6 for `java-language`.
- Done by: S20261102-1212-claudecode (claude-opus-5-5; writing and lab by the main session; java-orchestrator haiku, java-reviewer sonnet: CHANGES_REQUIRED then PASS in round 2)

### SEC-M01-05 · M · §5 Constructors and initialization order
- Status: `done` · Deps: SEC-M01-01, SEC-M01-02 · needs: none
- Files touched: `modules/01-java-oop-fundamentals.md` (region `SEC-M01-05`), lab `m01/s05/**` (main and test). `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M01](modules/M01.md) §1 (lab design) and §4 entry §5; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §5 (M01 §3) and their Notes (source errors become traps).
- Acceptance: the §2.2 subsections in order (the skeleton already omits Failure modes where M01 §4 skips it; any other gap only with a reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present; within the word budget of M01 §4; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3 (no Docker in this module), 4, 5, 6 for `java-language`.
- Done by: S20261102-1331-claudecode (claude-opus-5-5; writing and lab by the main session; java-orchestrator haiku, java-reviewer sonnet: PASS in round 1, 3 MINOR, none to fix)

### SEC-M01-06 · M · §6 Packages, access control and encapsulation
- Status: `done` · Deps: SEC-M01-01, SEC-M01-02 · needs: none
- Files touched: `modules/01-java-oop-fundamentals.md` (region `SEC-M01-06`), lab `m01/s06/**` (main and test). `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M01](modules/M01.md) §1 (lab design) and §4 entry §6; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §6 (M01 §3) and their Notes (source errors become traps).
- Acceptance: the §2.2 subsections in order (the skeleton already omits Failure modes where M01 §4 skips it; any other gap only with a reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present; within the word budget of M01 §4; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3 (no Docker in this module), 4, 5, 6 for `java-language`.
- Done by: S20261102-1341-claudecode (claude-opus-5-5; writing and lab by the main session through the shell; plan: java-orchestrator (haiku); Java review: java-reviewer (sonnet), PASS in round 1)

### SEC-M01-07 · M · §7 Inheritance, composition and `Object`
- Status: `done` · Deps: SEC-M01-01, SEC-M01-02 · needs: none
- Files touched: `modules/01-java-oop-fundamentals.md` (region `SEC-M01-07`), lab `m01/s07/**` (main and test). `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M01](modules/M01.md) §1 (lab design) and §4 entry §7; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §7 (M01 §3) and their Notes (source errors become traps).
- Acceptance: the §2.2 subsections in order (the skeleton already omits Failure modes where M01 §4 skips it; any other gap only with a reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present; within the word budget of M01 §4; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3 (no Docker in this module), 4, 5, 6 for `java-language`.
- Done by: S20261102-1918-claudecode (claude-opus-5-5; orchestrator haiku, reviewer sonnet PASS)

### SEC-M01-08 · L · §8 Polymorphism: overloading, overriding and dispatch
- Status: `done` · Deps: SEC-M01-01, SEC-M01-02 · needs: none
- Files touched: `modules/01-java-oop-fundamentals.md` (region `SEC-M01-08`), lab `m01/s08/**` (main and test). `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M01](modules/M01.md) §1 (lab design) and §4 entry §8; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §8 (M01 §3) and their Notes (source errors become traps).
- Acceptance: the §2.2 subsections in order (the skeleton already omits Failure modes where M01 §4 skips it; any other gap only with a reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present; within the word budget of M01 §4; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3 (no Docker in this module), 4, 5, 6 for `java-language`.
- Done by: S20261102-2105-claudecode (claude-opus-5-5); java-workflow: java-orchestrator (haiku), java-reviewer (sonnet) PASS round 2

### SEC-M01-09 · M · §9 Abstract classes and interfaces
- Status: `done` · Deps: SEC-M01-01, SEC-M01-02 · needs: none
- Files touched: `modules/01-java-oop-fundamentals.md` (region `SEC-M01-09`), lab `m01/s09/**` (main and test). `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M01](modules/M01.md) §1 (lab design) and §4 entry §9; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §9 (M01 §3) and their Notes (source errors become traps).
- Acceptance: the §2.2 subsections in order (the skeleton already omits Failure modes where M01 §4 skips it; any other gap only with a reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present; within the word budget of M01 §4; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3 (no Docker in this module), 4, 5, 6 for `java-language`.
- Done by: S20261105-1850-claudecode (claude-opus-5-5); java-workflow: java-orchestrator, java-tester, java-implementer, java-reviewer PASS round 3

### SEC-M01-10 · M · §10 `static`, `final` and constants
- Status: `done` · Deps: SEC-M01-01, SEC-M01-02 · needs: none
- Files touched: `modules/01-java-oop-fundamentals.md` (region `SEC-M01-10`), lab `m01/s10/**` (main and test). `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M01](modules/M01.md) §1 (lab design) and §4 entry §10; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §10 (M01 §3) and their Notes (source errors become traps).
- Acceptance: the §2.2 subsections in order (the skeleton already omits Failure modes where M01 §4 skips it; any other gap only with a reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present; within the word budget of M01 §4; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3 (no Docker in this module), 4, 5, 6 for `java-language`.
- Done by: S20261105-2130-claudecode (claude-opus-5-5); java-workflow: java-orchestrator, java-tester, java-implementer, java-reviewer (sonnet) PASS round 1

### SEC-M01-11 · M · §11 Nested types
- Status: `done` · Deps: SEC-M01-01, SEC-M01-02 · needs: none
- Files touched: `modules/01-java-oop-fundamentals.md` (region `SEC-M01-11`), lab `m01/s11/**` (main and test). `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M01](modules/M01.md) §1 (lab design) and §4 entry §11; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §11 (M01 §3) and their Notes (source errors become traps).
- Acceptance: the §2.2 subsections in order (the skeleton already omits Failure modes where M01 §4 skips it; any other gap only with a reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present; within the word budget of M01 §4; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3 (no Docker in this module), 4, 5, 6 for `java-language`.
- Done by: S20261105-2146-claudecode (claude-opus-5-5); java-workflow: java-orchestrator, java-tester, java-implementer, java-reviewer (all sonnet) PASS round 1

### SEC-M01-12 · M · §12 Enums
- Status: `done` · Deps: SEC-M01-01, SEC-M01-02 · needs: none
- Files touched: `modules/01-java-oop-fundamentals.md` (region `SEC-M01-12`), lab `m01/s12/**` (main and test). `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M01](modules/M01.md) §1 (lab design) and §4 entry §12; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §12 (M01 §3) and their Notes (source errors become traps).
- Acceptance: the §2.2 subsections in order (the skeleton already omits Failure modes where M01 §4 skips it; any other gap only with a reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present; within the word budget of M01 §4; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3 (no Docker in this module), 4, 5, 6 for `java-language`.
- Done by: S20261105-2154-claudecode (claude-opus-5-5; subagents on sonnet)

### SEC-M01-13 · M · §13 Wrappers, autoboxing and the `Integer` cache
- Status: `done` · Deps: SEC-M01-01, SEC-M01-02 · needs: none
- Files touched: `modules/01-java-oop-fundamentals.md` (region `SEC-M01-13`), lab `m01/s13/**` (main and test). `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M01](modules/M01.md) §1 (lab design) and §4 entry §13; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §13 (M01 §3) and their Notes (source errors become traps).
- Acceptance: the §2.2 subsections in order (the skeleton already omits Failure modes where M01 §4 skips it; any other gap only with a reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present; within the word budget of M01 §4; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3 (no Docker in this module), 4, 5, 6 for `java-language`.
- Done by: S20261105-2202-claudecode (claude-opus-5-5; subagents on sonnet)

### QB-M01-01 · M · Q01.01–Q01.08
- Status: `done` · Deps: SEC-M01-01, -02, -03 · needs: none
- Files touched: `modules/01-java-oop-fundamentals.md` (region `QB-M01-01`), lab `m01/outputs/**` (main `Q01_mm` classes and their tests), `SOURCES.md`
- Inputs: [M01](modules/M01.md) §5 rows Q01.01–Q01.08 and §3 (ledger rows of each question, with Notes); STYLE-GUIDE §5, §7.3–7.5; [QUALITY-BAR](QUALITY-BAR.md) C, D; the sections each question drills.
- Acceptance: each question has the anchor and heading of the skeleton unchanged, a `<!-- ledger: … -->` line listing its M01 §5 rows plus their duplicates (M01 §3), and all five answer parts (QUALITY-BAR D1); every `Output` answer asserted by a test whose `@DisplayName` starts with its ID (compile-time ones through `InMemoryCompiler`); Production scenario answers follow D9; follow-ups answered; ~215 words per question on average (M01 budget); Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261105-2210-claudecode, claude-opus-5-5 (java-workflow subagents on sonnet)

### QB-M01-02 · M · Q01.09–Q01.16
- Status: `done` · Deps: SEC-M01-03 to -07 · needs: none
- Files touched: `modules/01-java-oop-fundamentals.md` (region `QB-M01-02`), lab `m01/outputs/**` (main `Q01_mm` classes and their tests), `SOURCES.md`
- Inputs: [M01](modules/M01.md) §5 rows Q01.09–Q01.16 and §3 (ledger rows of each question, with Notes); STYLE-GUIDE §5, §7.3–7.5; [QUALITY-BAR](QUALITY-BAR.md) C, D; the sections each question drills.
- Acceptance: each question has the anchor and heading of the skeleton unchanged, a `<!-- ledger: … -->` line listing its M01 §5 rows plus their duplicates (M01 §3), and all five answer parts (QUALITY-BAR D1); every `Output` answer asserted by a test whose `@DisplayName` starts with its ID (compile-time ones through `InMemoryCompiler`); Production scenario answers follow D9; follow-ups answered; ~215 words per question on average (M01 budget); Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261107-0809-claudecode (claude-opus-5-5; java-workflow subagents on sonnet; java-reviewer PASS)

### QB-M01-03 · M · Q01.17–Q01.24
- Status: `done` · Deps: SEC-M01-07 to -09 · needs: none
- Files touched: `modules/01-java-oop-fundamentals.md` (region `QB-M01-03`), lab `m01/outputs/**` (main `Q01_mm` classes and their tests), `SOURCES.md`
- Inputs: [M01](modules/M01.md) §5 rows Q01.17–Q01.24 and §3 (ledger rows of each question, with Notes); STYLE-GUIDE §5, §7.3–7.5; [QUALITY-BAR](QUALITY-BAR.md) C, D; the sections each question drills.
- Acceptance: each question has the anchor and heading of the skeleton unchanged, a `<!-- ledger: … -->` line listing its M01 §5 rows plus their duplicates (M01 §3), and all five answer parts (QUALITY-BAR D1); every `Output` answer asserted by a test whose `@DisplayName` starts with its ID (compile-time ones through `InMemoryCompiler`); Production scenario answers follow D9; follow-ups answered; ~215 words per question on average (M01 budget); Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261107-0822-claudecode (claude-opus-5-5; java-workflow subagents on sonnet; java-reviewer PASS round 1, 3 MINOR)

### QB-M01-04 · M · Q01.25–Q01.28
- Status: `done` · Deps: SEC-M01-10 to -13 · needs: none
- Files touched: `modules/01-java-oop-fundamentals.md` (region `QB-M01-04`), lab `m01/outputs/**` (main `Q01_mm` classes and their tests), `SOURCES.md`
- Inputs: [M01](modules/M01.md) §5 rows Q01.25–Q01.28 and §3 (ledger rows of each question, with Notes); STYLE-GUIDE §5, §7.3–7.5; [QUALITY-BAR](QUALITY-BAR.md) C, D; the sections each question drills.
- Acceptance: each question has the anchor and heading of the skeleton unchanged, a `<!-- ledger: … -->` line listing its M01 §5 rows plus their duplicates (M01 §3), and all five answer parts (QUALITY-BAR D1); every `Output` answer asserted by a test whose `@DisplayName` starts with its ID (compile-time ones through `InMemoryCompiler`); Production scenario answers follow D9; follow-ups answered; ~215 words per question on average (M01 budget); Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261107-0841-claudecode (claude-opus-5-5; prose only, no lab change, no subagents)

### EX-M01-01 · M · Ex01.1 · An order total that cannot overflow or lose a cent
- Status: `done` · Deps: SEC-M01-02, SEC-M01-13 · needs: none
- Files touched: `modules/01-java-oop-fundamentals.md` (region `EX-M01-01`), lab `m01/ex1/**` (main: starting code under `ex1/broken/` if the exercise starts from broken code, and the solution; test: one test per criterion), `SOURCES.md`
- Inputs: [M01](modules/M01.md) §6 row Ex01.1; STYLE-GUIDE §7.1, §8.1; [QUALITY-BAR](QUALITY-BAR.md) E; the sections it uses.
- Acceptance: QUALITY-BAR E1 anatomy; every M01 §6 criterion has a test `@DisplayName("Ex01.1 · …")` and every such test maps to a criterion (E2); the solution follows STYLE-GUIDE §7.1 (E4); ~330 words of prose; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261107-0852-claudecode (claude-opus-5-5 main session and prose; java-orchestrator, java-tester, java-implementer, java-reviewer on sonnet)

### EX-M01-02 · M · Ex01.2 · Shipping rules as an enum with behaviour
- Status: `done` · Deps: SEC-M01-08, -09, -12 · needs: none
- Files touched: `modules/01-java-oop-fundamentals.md` (region `EX-M01-02`), lab `m01/ex2/**` (main: starting code under `ex2/broken/` if the exercise starts from broken code, and the solution; test: one test per criterion), `SOURCES.md`
- Inputs: [M01](modules/M01.md) §6 row Ex01.2; STYLE-GUIDE §7.1, §8.1; [QUALITY-BAR](QUALITY-BAR.md) E; the sections it uses.
- Acceptance: QUALITY-BAR E1 anatomy; every M01 §6 criterion has a test `@DisplayName("Ex01.2 · …")` and every such test maps to a criterion (E2); the solution follows STYLE-GUIDE §7.1 (E4); ~330 words of prose; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261107-0900-claudecode (claude-opus-5-5 main session and prose; java-orchestrator, java-tester, java-implementer, java-reviewer on sonnet)

### EX-M01-03 · M · Ex01.3 · Repair a leaky, fragile listener registry
- Status: `done` · Deps: SEC-M01-05, -07, -11 · needs: none
- Files touched: `modules/01-java-oop-fundamentals.md` (region `EX-M01-03`), lab `m01/ex3/**` (main: starting code under `ex3/broken/` if the exercise starts from broken code, and the solution; test: one test per criterion), `SOURCES.md`
- Inputs: [M01](modules/M01.md) §6 row Ex01.3; STYLE-GUIDE §7.1, §8.1; [QUALITY-BAR](QUALITY-BAR.md) E; the sections it uses.
- Acceptance: QUALITY-BAR E1 anatomy; every M01 §6 criterion has a test `@DisplayName("Ex01.3 · …")` and every such test maps to a criterion (E2); the solution follows STYLE-GUIDE §7.1 (E4); ~330 words of prose; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261107-0912-claudecode (claude-opus-5-5 main session and prose; java-orchestrator, java-tester, java-implementer, java-reviewer on sonnet)

### CLOSE-M01 · M
- Status: `done` · Deps: every SEC, QB and EX task of M01 · needs: none
- Files touched: `modules/01-java-oop-fundamentals.md` (the three `CLOSE-M01` regions: Summary, Check your understanding, Connections), the ledgers in `_meta/sources/` (status `mapped` → `written` for the rows homed in 01, per M01 §3), `PROGRESS.md` (row 01), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: the whole module; [M01](modules/M01.md) §2, §3; STYLE-GUIDE §2.3, §9; [QUALITY-BAR](QUALITY-BAR.md) (all items).
- Acceptance: QUALITY-BAR F1–F4 and every other item checked with its command, one line per item in the LOG; `grep -c 'TASK:' modules/01-java-oop-fundamentals.md` prints 0; Standard checks row 8 (full build, `-DexcludedGroups=docker` if Docker is absent) plus rows 4, 5, 6; module-stats row 01 has no flag and prose ≤ 19,400 (SYLLABUS §9 decision 18); ledger rows of M01 §3 set to `written` (secondary mentions untouched).
- Done by: S20261107-0925-claudecode (claude-opus-5-5, main session; prose only, no Java change, so no java-workflow subagents)

### REVIEW-M01 · L
- Status: `done` · Deps: `CLOSE-M01` (and every SEC, QB, EX task of module 01) · needs: none · independent per RUN.md §4 (a different session from every `Done by` of module 01, or a fresh read-only subagent that receives only the module path, QUALITY-BAR, STYLE-GUIDE and the module plan; prefer a different model)
- Files touched: `_meta/reviews/REVIEW-M01.md`, `_meta/TASKS.md` (append `FIX-M01-nn`), `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: `modules/01-java-oop-fundamentals.md`, `_meta/modules/M01.md`, [QUALITY-BAR](QUALITY-BAR.md), STYLE-GUIDE, `labs/java-language/`
- Acceptance: every QUALITY-BAR item checked with evidence; findings listed with severity and turned into FIX tasks; `Done by` records which review route was used.
- Done by: S20261107-0959-claudecode (route: fresh read-only subagent, general-purpose on sonnet, given only the module, M01, QUALITY-BAR, STYLE-GUIDE and the lab; review in `_meta/reviews/REVIEW-M01.md`, verdict CHANGES_REQUIRED, 5 MAJOR, 7 MINOR, 11 NIT)

### FIX-M01-01 · S · Question-bank follow-ups and PS order (findings 1, 4)
- Status: `done` · Deps: REVIEW-M01 · needs: none
- Files touched: `modules/01-java-oop-fundamentals.md` (Q01.06, Q01.23, Q01.24, Q01.25, Q01.28), `SOURCES.md` (new URLs), `_meta/{TASKS,STATE,LOG}.md`
- Inputs: [REVIEW-M01](reviews/REVIEW-M01.md) findings 1, 4; STYLE-GUIDE; QUALITY-BAR.
- Acceptance: Q01.23 and Q01.24 have ≥ 2 answered follow-ups, each tagged; Q01.06 and Q01.28 read symptoms → hypotheses → evidence → fix → prevention and monitoring; Q01.25 and Q01.28 add monitoring and evidence for the other hypotheses (D1, D9 pass); No prose limit (SYLLABUS §9 decision 19), but no filler. Standard checks rows 5, 6.
- Done by: S20261107-0959-claudecode (claude-opus-5-5, main session)

### FIX-M01-02 · S · Diagrams (findings 2, 6, 12)
- Status: `done` · Deps: REVIEW-M01 · needs: none
- Files touched: `modules/01-java-oop-fundamentals.md` (§2, §7, §10, §11, §12, §13 diagrams), `SOURCES.md` (new URL), `_meta/{TASKS,STATE,LOG}.md`
- Inputs: [REVIEW-M01](reviews/REVIEW-M01.md) findings 2, 6, 12; JLS 5.1.2; `AbstractSet` Javadoc (Java 25); STYLE-GUIDE; QUALITY-BAR.
- Acceptance: §10 and §11 diagrams have a "What to notice" sentence; §2 `long → float` is dotted and the sentence matches JLS 5.1.2; §7 diagram has `AbstractSet` in the chain plus a tagged sentence on why extending it is safe (B3 passes); No prose limit (SYLLABUS §9 decision 19), but no filler. Standard checks rows 5, 6.
- Done by: S20261107-0959-claudecode (claude-opus-5-5, main session)

### FIX-M01-03 · S · Lab tags and markers (findings 3, 8; NITs 14, 15, 18)
- Status: `done` · Deps: REVIEW-M01 · needs: none
- Files touched: `modules/01-java-oop-fundamentals.md` (L275, 293, 1872, 1873, 1946, 2142, 1505, 289, 291, 1197, exercise links), `SOURCES.md` (new URLs), `_meta/reviews/REVIEW-M01.md` (main-session note), `_meta/{TASKS,STATE,LOG}.md`
- Inputs: [REVIEW-M01](reviews/REVIEW-M01.md) findings 3, 8, NITs 14, 15, 18; `Integer` Javadoc (Java 25); STYLE-GUIDE; QUALITY-BAR.
- Acceptance: each of the six sentences names its existing test with a `[Lab: …]` link; L1505 carries the §4.2 deprecated-for-removal marker (since 16) with a Doc tag; JLS section numbers corrected; exercise links use `#ex01-n`; L1197 fragment folded (C3, C4 pass). Amended in the task: the marker follows the JDK 25 source, `[Deprecated since Java 9 — use valueOf]` (no `forRemoval`), not the review's "since 16"; No prose limit (SYLLABUS §9 decision 19), but no filler. Standard checks rows 5, 6.
- Done by: S20261107-0959-claudecode (claude-opus-5-5, main session)

### FIX-M01-04 · M · Production-scenario callouts and §8/§10 gaps (findings 5, 10, 11)
- Status: `done` · Deps: REVIEW-M01 · needs: none
- Files touched: `modules/01-java-oop-fundamentals.md` (§8, §10, §13), lab files only if a new Excerpt needs a test (`labs/java-language/src/{main,test}/java/dev/interview/javalanguage/m01/`), `_meta/{TASKS,STATE,LOG}.md`
- Inputs: [REVIEW-M01](reviews/REVIEW-M01.md) findings 5, 10, 11; JLS 13.4.9, JVMS 5.4.6, JDK 11 release notes; STYLE-GUIDE; QUALITY-BAR.
- Carried from FIX-M01-07: change "initialised" to "initialized" in the `Tax.java` comment and its §10 Complete snippet (NIT 13), keeping them byte-equal.
- Acceptance: §10 and §13 callouts give evidence, fix and prevention; §10 Code has an approach with steps and shows inlining (Excerpt of `ConstantInliningTest` or `javap -c` output, tagged); §8 has a Failure modes subsection and a Version notes callout for the Java 11 change (B10 passes); if Java changed, the java-workflow skill was followed and Standard checks rows 3, 4 pass; No prose limit (SYLLABUS §9 decision 19), but no filler. Standard checks rows 5, 6.
- Done by: S20261107-1313-claudecode (claude-opus-5-5, main session; java-workflow for the `Tax.java` comment: java-orchestrator plan, java-implementer, java-reviewer PASS)

### FIX-M01-05 · S · Launch-protocol claim (finding 7, disputed)
- Status: `done` · Deps: REVIEW-M01 · needs: none
- Files touched: `modules/01-java-oop-fundamentals.md` (L59, unchanged), `_meta/reviews/REVIEW-M01.md` (main-session note), `_meta/{TASKS,STATE,LOG}.md`
- Inputs: [REVIEW-M01](reviews/REVIEW-M01.md) finding 7 and its main-session note; JEP 512 text, JLS 12.1.4 (Java 25); STYLE-GUIDE; QUALITY-BAR.
- Acceptance: JEP 512's selection order is quoted in the LOG; L59 matches it (unchanged if it already does); any changed claim tagged; if a test is added, the java-workflow skill was followed and rows 3, 4 pass; No prose limit (SYLLABUS §9 decision 19), but no filler. Standard checks rows 5, 6.
- Done by: S20261107-0959-claudecode (claude-opus-5-5, main session; finding rejected, no module edit)

### FIX-M01-06 · M · Misconceptions: why the myth exists (finding 9)
- Status: `done` · Deps: REVIEW-M01 · needs: none
- Files touched: `modules/01-java-oop-fundamentals.md` (traps at L148, 251, 448, 576, 578, 670–673, 814–815, 922–924, 1170–1172), `_meta/{TASKS,STATE,LOG}.md`
- Inputs: [REVIEW-M01](reviews/REVIEW-M01.md) finding 9; STYLE-GUIDE; QUALITY-BAR.
- Acceptance: each listed trap gives, in one clause, why the myth exists (B7 passes); No prose limit (SYLLABUS §9 decision 19), but no filler. Standard checks rows 5, 6.
- Done by: S20261107-1024-claudecode (claude-opus-5-5, main session; started in Small mode on Jorge's instruction to continue)

### FIX-M01-07 · S · Polish NITs (13, 16, 17, 19–23), optional
- Status: `done` · Deps: REVIEW-M01 · needs: none
- Files touched: `modules/01-java-oop-fundamentals.md`, `labs/java-language/src/main/java/dev/interview/javalanguage/m01/` (the `Tax` comment, NIT 13), `_meta/{TASKS,STATE,LOG}.md`
- Inputs: [REVIEW-M01](reviews/REVIEW-M01.md) NITs 13, 16, 17, 19–23; JDK 18 release notes (bug id); STYLE-GUIDE; QUALITY-BAR.
- Acceptance: each NIT fixed or recorded as declined in the LOG; spelling unified with links updated; JDK bug id confirmed against the release note; if Java changed, rows 3, 4 pass; No prose limit (SYLLABUS §9 decision 19), but no filler. Standard checks rows 5, 6.
- Done by: S20261107-1024-claudecode (claude-opus-5-5, main session). NIT 13 lab part (`Tax.java` comment "initialised") deferred to FIX-M01-04, which rewrites §10 Code through java-workflow.

### PLAN-M02 · M
- Status: `done` · Deps: G1 (ticked), REVIEW-M01 fixes done · needs: none
- Files touched: `_meta/modules/M02.md`, `modules/02-java-equality-immutability-records.md` (skeleton with `<!-- TASK: <ID> -->` regions, STYLE-GUIDE §2.4), `labs/java-language/**` (package `dev.interview.javalanguage.m02`: one smoke test), `_meta/TASKS.md` (append SEC, QB, EX, CLOSE tasks), `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: RUN.md §9; SYLLABUS §1 row 02, §4 module 02 checklist (and the 04, 05, 07, 11, 23, 51 boundaries), §5, §9; STYLE-GUIDE; [QUALITY-BAR](QUALITY-BAR.md); ledger rows targeting 02 (`core-java-240.md`, `honeywell-optum-md.md`, `spring-pdf.md`, plus secondary mentions); `labs/java-language/`; the `### Q` headings of modules 01 and 17; [M01](modules/M01.md) as the shape reference.
- Acceptance: the RUN.md §9 outputs 1 to 4; breadth gate (every SYLLABUS 02 checkbox and every ledger row targeting 02 has a section, a question or a recorded reason); the skeleton has every heading and anchor; Standard checks rows 3 (no Docker needed), 4, 5, 6 pass for `java-language`; SEC, QB, EX, CLOSE tasks appended with inputs, files, `needs:` and acceptance.
- Done by: S20261107-1313-claudecode (claude-opus-5-5, main session; smoke test by java-workflow: java-orchestrator and java-tester (sonnet), java-reviewer PASS with 1 MINOR on a handoff note)

Appended by PLAN-M02 (S20261107-1313-claudecode). Plan: [M02](modules/M02.md). Shared rules for every task below: write only inside the task's own `<!-- TASK: <ID> -->` region(s) of `modules/02-java-equality-immutability-records.md`, in one edit at the end; lab paths are under `labs/java-language/src/{main,test}/java/dev/interview/javalanguage/m02/` (main and test mirror each other); `m01.support.OutputCapture` and `m01.support.InMemoryCompiler` are read-only; `SOURCES.md` under a "02 java-equality-immutability-records" heading for every new URL; `VERSIONS.md` only to add a Java feature-status row the task verified (JEP 395, 390, 401); `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md` for bookkeeping. No task needs Docker or vision. Java 25 final features only (no `--enable-preview`). Every task that writes Java follows the java-workflow skill.

### SEC-M02-01 · M · §1 Identity vs equality and the `equals` contract
- Status: `done` · Deps: none · needs: none
- Files touched: `modules/02-java-equality-immutability-records.md` (region `SEC-M02-01`), lab `m02/s01/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M02](modules/M02.md) §1 (lab design) and §4 entry §1; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §1 (M02 §3) and their Notes (source errors become traps).
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M02 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present; about the word budget of M02 §4 (advisory, SYLLABUS §9 decision 19), no filler; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261107-2128-claudecode (claude-opus-5-5; prose by the main session; lab via java-workflow: orchestrator, tester, implementer on sonnet; java-reviewer PASS, 3 MINOR accepted)

### SEC-M02-02 · M · §2 `hashCode` and hash-based collections
- Status: `done` · Deps: SEC-M02-01 · needs: none
- Files touched: `modules/02-java-equality-immutability-records.md` (region `SEC-M02-02`), lab `m02/s02/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M02](modules/M02.md) §1 (lab design) and §4 entry §2; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §2 (M02 §3) and their Notes (source errors become traps).
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M02 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present; about the word budget of M02 §4 (advisory, SYLLABUS §9 decision 19), no filler; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261107-2128-claudecode (claude-opus-5-5; prose by the main session; lab via java-workflow: orchestrator, tester, implementer on sonnet; java-reviewer PASS, 2 MINOR accepted)

### SEC-M02-03 · M · §3 Equality across a class hierarchy
- Status: `done` · Deps: SEC-M02-01 · needs: none
- Files touched: `modules/02-java-equality-immutability-records.md` (region `SEC-M02-03`), lab `m02/s03/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M02](modules/M02.md) §1 (lab design) and §4 entry §3; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §3 (M02 §3) and their Notes (source errors become traps).
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M02 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present; about the word budget of M02 §4 (advisory, SYLLABUS §9 decision 19), no filler; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261107-2157-claudecode (claude-opus-5-5; java-workflow: orchestrator, tester, implementer, reviewer on sonnet)

### SEC-M02-04 · M · §4 Ordering: `Comparable` and `Comparator`
- Status: `done` · Deps: SEC-M02-01 · needs: none
- Files touched: `modules/02-java-equality-immutability-records.md` (region `SEC-M02-04`), lab `m02/s04/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M02](modules/M02.md) §1 (lab design) and §4 entry §4; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §4 (M02 §3) and their Notes (source errors become traps).
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M02 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present; about the word budget of M02 §4 (advisory, SYLLABUS §9 decision 19), no filler; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261107-2203-claudecode (claude-opus-5-5; prose by the main session; lab via java-workflow: orchestrator, tester, implementer, reviewer on sonnet; java-reviewer PASS, 3 MINOR accepted)

### SEC-M02-05 · M · §5 Immutability
- Status: `done` · Deps: none · needs: none
- Files touched: `modules/02-java-equality-immutability-records.md` (region `SEC-M02-05`), lab `m02/s05/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M02](modules/M02.md) §1 (lab design) and §4 entry §5; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §5 (M02 §3) and their Notes (source errors become traps).
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M02 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present; about the word budget of M02 §4 (advisory, SYLLABUS §9 decision 19), no filler; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261107-2304-claudecode (claude-opus-5-5; writing in the main session; java-workflow: orchestrator, tester, implementer, reviewer on sonnet; java-reviewer PASS, 2 MINOR accepted)

### SEC-M02-06 · L · §6 Records
- Status: `done` · Deps: SEC-M02-05 · needs: none
- Files touched: `modules/02-java-equality-immutability-records.md` (region `SEC-M02-06`), lab `m02/s06/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M02](modules/M02.md) §1 (lab design) and §4 entry §6; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §6 (M02 §3) and their Notes (source errors become traps).
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M02 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present; about the word budget of M02 §4 (advisory, SYLLABUS §9 decision 19), no filler; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261108-1727-claudecode (claude-opus-5-5; prose by the main session; lab via java-workflow: orchestrator, tester, implementer, reviewer on sonnet; java-reviewer CHANGES_REQUIRED (1 MAJOR, 3 MINOR) fixed by the main session, then PASS)

### SEC-M02-07 · M · §7 Building immutable objects: builders, withers and Lombok
- Status: `done` · Deps: SEC-M02-05, SEC-M02-06 · needs: none
- Files touched: `modules/02-java-equality-immutability-records.md` (region `SEC-M02-07`), lab `m02/s07/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M02](modules/M02.md) §1 (lab design) and §4 entry §7; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §7 (M02 §3) and their Notes (source errors become traps).
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M02 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present; about the word budget of M02 §4 (advisory, SYLLABUS §9 decision 19), no filler; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261108-1738-claudecode (claude-opus-5-5; java-workflow orchestrator/tester/implementer/reviewer on sonnet)

### SEC-M02-08 · M · §8 Value-based classes and identity
- Status: `done` · Deps: SEC-M02-01 · needs: none
- Files touched: `modules/02-java-equality-immutability-records.md` (region `SEC-M02-08`), lab `m02/s08/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M02](modules/M02.md) §1 (lab design) and §4 entry §8; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §8 (M02 §3) and their Notes (source errors become traps).
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M02 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present; about the word budget of M02 §4 (advisory, SYLLABUS §9 decision 19), no filler; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261108-1849-claudecode (claude-opus-5-5; java-workflow: orchestrator, tester, implementer, reviewer on sonnet)

### QB-M02-01 · M · Q02.01–Q02.08
- Status: `done` · Deps: SEC-M02-01, -02 · needs: none
- Files touched: `modules/02-java-equality-immutability-records.md` (region `QB-M02-01`), lab `m02/outputs/**` (main `Q02_mm` classes and their tests), `SOURCES.md`
- Inputs: [M02](modules/M02.md) §5 rows Q02.01–Q02.08 and §3 (ledger rows of each question, with Notes); STYLE-GUIDE §5, §7.3–7.5; [QUALITY-BAR](QUALITY-BAR.md) C, D; the sections each question drills.
- Acceptance: each question has the anchor and heading of the skeleton unchanged, a `<!-- ledger: … -->` line listing its M02 §5 rows plus their duplicates (M02 §3), and all five answer parts (QUALITY-BAR D1); every `Output` answer asserted by a test whose `@DisplayName` starts with its ID (compile-time ones through `InMemoryCompiler`; hash-order and identity outcomes as permitted sets, STYLE-GUIDE §7.5); Production scenario answers follow D9; follow-ups answered; ~220 words per question on average (advisory); Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261115-0835-claudecode (claude-opus-5-5; java-workflow: orchestrator and reviewer on sonnet, tests and code written by the main session through the shell per the background write-guard note)

### FIX-M02-01 · S · §2 Production scenario names a legal hashCode as the cause
- Status: `done` · Deps: SEC-M02-02 · needs: none · Source: finding during QB-M02-01 (S20261115-0835-claudecode)
- Files touched: `modules/02-java-equality-immutability-records.md` (region `SEC-M02-02`, the `Production scenario` callout only)
- Inputs: the callout in §2 "Production scenario: a cache's hit rate collapses…"; Q02.08 hypotheses (region QB-M02-01); [Doc: Object.hashCode Javadoc, Java 25].
- Finding: the callout's evidence list says "a new field in `equals` but not in `hashCode`". That is legal (equal objects still hash alike; it only costs collisions). The breaking change is the reverse: `hashCode` reads a field that `equals` ignores (as §2 Best practices and Q02.08 say).
- Acceptance: the phrase is replaced by "a field read by `hashCode` but ignored by `equals`" (or equivalent), consistent with §2 Best practices and Q02.08; no other text changes; Standard checks rows 5, 6.
- Done by: S20261115-0835-claudecode (claude-opus-5-5; self-found during QB-M02-01, one-phrase fix; Q02.08 is the independent statement of the same hypotheses)

### QB-M02-02 · M · Q02.09–Q02.16
- Status: `done` · Deps: SEC-M02-03, -04, -05 · needs: none
- Files touched: `modules/02-java-equality-immutability-records.md` (region `QB-M02-02`), lab `m02/outputs/**` (main `Q02_mm` classes and their tests), `SOURCES.md`
- Inputs: [M02](modules/M02.md) §5 rows Q02.09–Q02.16 and §3 (ledger rows of each question, with Notes); STYLE-GUIDE §5, §7.3–7.5; [QUALITY-BAR](QUALITY-BAR.md) C, D; the sections each question drills.
- Acceptance: each question has the anchor and heading of the skeleton unchanged, a `<!-- ledger: … -->` line listing its M02 §5 rows plus their duplicates (M02 §3), and all five answer parts (QUALITY-BAR D1); every `Output` answer asserted by a test whose `@DisplayName` starts with its ID (compile-time ones through `InMemoryCompiler`; hash-order and identity outcomes as permitted sets, STYLE-GUIDE §7.5); Production scenario answers follow D9; follow-ups answered; ~220 words per question on average (advisory); Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261115-0846-claudecode (claude-fable-5-2; java-workflow: orchestrator and reviewer on sonnet, reviewer PASS round 1; tests and code written by the main session through the shell per the background write-guard note)

### QB-M02-03 · M · Q02.17–Q02.22
- Status: `done` · Deps: SEC-M02-05, -06, -07, -08 · needs: none
- Files touched: `modules/02-java-equality-immutability-records.md` (region `QB-M02-03`), lab `m02/outputs/**` (main `Q02_mm` classes and their tests), `SOURCES.md`
- Inputs: [M02](modules/M02.md) §5 rows Q02.17–Q02.22 and §3 (ledger rows of each question, with Notes); STYLE-GUIDE §5, §7.3–7.5; [QUALITY-BAR](QUALITY-BAR.md) C, D; the sections each question drills.
- Acceptance: each question has the anchor and heading of the skeleton unchanged, a `<!-- ledger: … -->` line listing its M02 §5 rows plus their duplicates (M02 §3), and all five answer parts (QUALITY-BAR D1); every `Output` answer asserted by a test whose `@DisplayName` starts with its ID (compile-time ones through `InMemoryCompiler`; hash-order and identity outcomes as permitted sets, STYLE-GUIDE §7.5); Production scenario answers follow D9; follow-ups answered; ~220 words per question on average (advisory); Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261115-0846-claudecode (claude-fable-5-2; java-workflow: orchestrator and reviewer on sonnet, reviewer PASS round 1; test and code written by the main session through the shell per the background write-guard note)

### EX-M02-01 · M · Ex02.1 · A `Money` value type that behaves the same in every collection
- Status: `done` · Deps: SEC-M02-02, SEC-M02-04, SEC-M02-06 · needs: none
- Files touched: `modules/02-java-equality-immutability-records.md` (region `EX-M02-01`), lab `m02/ex1/**` (main: starting code under `ex1/broken/` if the exercise starts from broken code, and the solution; test: one test per criterion), `SOURCES.md`
- Inputs: [M02](modules/M02.md) §6 row Ex02.1; STYLE-GUIDE §7.1, §8.1; [QUALITY-BAR](QUALITY-BAR.md) E; the sections it uses.
- Acceptance: QUALITY-BAR E1 anatomy; every M02 §6 criterion has a test `@DisplayName("Ex02.1 · …")` and every such test maps to a criterion (E2); the solution follows STYLE-GUIDE §7.1 (E4); ~330 words of prose; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261115-0846-claudecode (claude-fable-5-2; java-workflow: orchestrator and reviewer on sonnet, reviewer PASS round 1; tests and code written by the main session through the shell per the background write-guard note)

### EX-M02-02 · M · Ex02.2 · An immutable `Order` with a builder and withers
- Status: `done` · Deps: SEC-M02-05, SEC-M02-07 · needs: none
- Files touched: `modules/02-java-equality-immutability-records.md` (region `EX-M02-02`), lab `m02/ex2/**` (main: starting code under `ex2/broken/` if the exercise starts from broken code, and the solution; test: one test per criterion), `SOURCES.md`
- Inputs: [M02](modules/M02.md) §6 row Ex02.2; STYLE-GUIDE §7.1, §8.1; [QUALITY-BAR](QUALITY-BAR.md) E; the sections it uses.
- Acceptance: QUALITY-BAR E1 anatomy; every M02 §6 criterion has a test `@DisplayName("Ex02.2 · …")` and every such test maps to a criterion (E2); the solution follows STYLE-GUIDE §7.1 (E4); ~330 words of prose; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261115-1722-claudecode (claude-fable-5-2; java-workflow: orchestrator and reviewer on sonnet, reviewer PASS round 1; test and code written by the main session through the shell per the background write-guard note)

### EX-M02-03 · M · Ex02.3 · Repair a broken equality hierarchy and its sort
- Status: `done` · Deps: SEC-M02-03, SEC-M02-04 · needs: none
- Files touched: `modules/02-java-equality-immutability-records.md` (region `EX-M02-03`), lab `m02/ex3/**` (main: starting code under `ex3/broken/` if the exercise starts from broken code, and the solution; test: one test per criterion), `SOURCES.md`
- Inputs: [M02](modules/M02.md) §6 row Ex02.3; STYLE-GUIDE §7.1, §8.1; [QUALITY-BAR](QUALITY-BAR.md) E; the sections it uses.
- Acceptance: QUALITY-BAR E1 anatomy; every M02 §6 criterion has a test `@DisplayName("Ex02.3 · …")` and every such test maps to a criterion (E2); the solution follows STYLE-GUIDE §7.1 (E4); ~330 words of prose; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261115-1722-claudecode (claude-fable-5-2; java-workflow: orchestrator and reviewer on sonnet, reviewer PASS round 1; test and code written by the main session through the shell per the background write-guard note)

### CLOSE-M02 · M
- Status: `done` · Deps: every SEC, QB and EX task of M02 · needs: none
- Files touched: `modules/02-java-equality-immutability-records.md` (the three `CLOSE-M02` regions: Summary, Check your understanding, Connections), the ledgers in `_meta/sources/` (status `mapped` → `written` for the rows homed in 02, per M02 §3), `PROGRESS.md` (row 02), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: the whole module; [M02](modules/M02.md) §2, §3; STYLE-GUIDE §2.3, §9; [QUALITY-BAR](QUALITY-BAR.md) (all items).
- Acceptance: QUALITY-BAR F1–F4 and every other item checked with its command, one line per item in the LOG; `grep -c 'TASK:' modules/02-java-equality-immutability-records.md` prints 0; Standard checks row 8 (full build, `-DexcludedGroups=docker` if Docker is absent) plus rows 4, 5, 6; module-stats row 02 has no flag; ledger rows of M02 §3 with primary target 02 set to `written` (secondary mentions untouched).
- Done by: S20261115-1722-claudecode (claude-fable-5-2; main session, no subagents, one full build)

### FIX-M02-02 · S · Six test Excerpts in §2–§7 also carry a `<sub>Source:` line
- Status: `done` · Deps: CLOSE-M02 · needs: none · Source: finding during CLOSE-M02 (QUALITY-BAR C7, S20261115-1722-claudecode)
- Files touched: `modules/02-java-equality-immutability-records.md` (the six `<sub>Source:` lines only)
- Inputs: STYLE-GUIDE §7.3 (a Complete block carries `<sub>Source:`; an Excerpt carries the `// Excerpt of labs/…` first line); the six blocks, one per `### Code` of §2 to §7, excerpting `HashContractTest`, `HierarchyEqualityTest`, `OrderingTest`, `ImmutabilityTest`, `RecordsTest`, `BuildersAndWithersTest`.
- Finding: each of the six blocks starts with `// Excerpt of …` and is followed by a `<sub>Source: …</sub>` line, so it is marked as both kinds. The content is correct: every line was found in order in its file (script, CLOSE-M02).
- Acceptance: the six `<sub>Source:` lines under Excerpt blocks are removed (the test stays linked from the section's `[Lab: …]` tags; if a block's test is linked nowhere else, the link moves into the sentence that introduces the block); no other text changes; every `<sub>Source:` left in the module sits under a block equal to its file; Standard checks rows 5, 6.
- Done by: S20261115-1722-claudecode (claude-fable-5-2; self-found during CLOSE-M02, mechanical removal by script; REVIEW-M02 re-checks C7 independently)

### REVIEW-M02 · L
- Status: `done` · Deps: CLOSE-M02 · needs: none
- Files touched: `_meta/reviews/REVIEW-M02.md`, `_meta/TASKS.md` (FIX tasks), `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: RUN.md §4 (independent review); the module file; [M02](modules/M02.md); STYLE-GUIDE; [QUALITY-BAR](QUALITY-BAR.md).
- Acceptance: run in a session different from every `Done by` of M02's tasks, or by a fresh read-only subagent given only the module path, QUALITY-BAR, STYLE-GUIDE and M02; every finding has a severity, location and fix, and becomes a FIX task or a recorded rejection.
- Done by: S20261115-1847-claudecode (route: fresh read-only subagent, general-purpose on claude-opus-5-5, given only the module, M02, QUALITY-BAR, STYLE-GUIDE and the m02 lab, plus SOURCES.md for C8; writers ran on claude-fable-5-2; review in `_meta/reviews/REVIEW-M02.md`, verdict CHANGES_REQUIRED, 3 MAJOR, 7 MINOR, 5 NIT, 17 findings → FIX-M02-03..08)

### FIX-M02-03 · S · Java 25 record-constructor rule (JEP 513)
- Status: `done` · Deps: REVIEW-M02 · needs: none · Source: REVIEW-M02 findings 1
- Files touched: `modules/02-java-equality-immutability-records.md`, `SOURCES.md`, `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: [REVIEW-M02](reviews/REVIEW-M02.md) (the findings named), the module file, STYLE-GUIDE; the lab test named when a Lab tag changes.
- Acceptance: JEP 513 text read first (if it does not allow a prologue before `this(…)` in a non-canonical record constructor, the finding is rejected in REVIEW-M02 and the text left unchanged); L842, L852, L864, L2101 corrected with a `[Final since Java 25, JEP 513]` marker and Doc tag; JEP 513 URL under SOURCES.md 02; Standard checks rows 5 and 6 pass (02 flags none).
- Done by: S20261116-0839-claudecode (claude-opus-5-5, main session)

### FIX-M02-04 · S · Lab tags that overclaim
- Status: `done` · Deps: REVIEW-M02 · needs: none · Source: REVIEW-M02 findings 2, 3
- Files touched: `modules/02-java-equality-immutability-records.md`, `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: [REVIEW-M02](reviews/REVIEW-M02.md) (the findings named), the module file, STYLE-GUIDE; the lab test named when a Lab tag changes.
- Acceptance: each "in the lab" sentence at §6 L846, L850 and §8 L1407 claims only what its test asserts (prose narrowed; no test change, or, if a test is extended, the java-workflow skill is used and row 3 passes); Standard checks rows 5 and 6 pass (02 flags none).
- Done by: S20261116-0839-claudecode (claude-opus-5-5, main session)

### FIX-M02-05 · M · Production scenario callouts duplicate their questions
- Status: `done` · Deps: REVIEW-M02 · needs: none · Source: REVIEW-M02 findings 4
- Files touched: `modules/02-java-equality-immutability-records.md`, `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: [REVIEW-M02](reviews/REVIEW-M02.md) (the findings named), the module file, STYLE-GUIDE; the lab test named when a Lab tag changes.
- Acceptance: the §2, §4 and §5 callouts each describe an incident different from Q02.08, Q02.14 and Q02.17, using only facts already taught and tagged in their section; no sentence of a callout repeats its question; B10 still ≥ 2; Standard checks rows 5 and 6 pass (02 flags none).
- Done by: S20261116-0839-claudecode (claude-opus-5-5, main session)

### FIX-M02-06 · S · Repeated passages (Lombok, Timestamp, HashMap internals, class histogram)
- Status: `done` · Deps: REVIEW-M02 · needs: none · Source: REVIEW-M02 findings 5, 6, 7
- Files touched: `modules/02-java-equality-immutability-records.md`, `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: [REVIEW-M02](reviews/REVIEW-M02.md) (the findings named), the module file, STYLE-GUIDE; the lab test named when a Lab tag changes.
- Acceptance: Lombok version facts stated once (§7 How it actually works); `Timestamp` explained once (§3 L353); §2 tree-bin paragraph reduced to two sentences plus a link to 04; class histogram introduced once in §2 Failure modes; no anchor or tag lost (row 5); Standard checks rows 5 and 6 pass (02 flags none).
- Done by: S20261116-0839-claudecode (claude-opus-5-5, main session)

### FIX-M02-07 · S · Section mechanics: analogy, myth origins, §5 Version notes, markers, placement
- Status: `done` · Deps: REVIEW-M02 · needs: none · Source: REVIEW-M02 findings 8–15
- Files touched: `modules/02-java-equality-immutability-records.md`, `SOURCES.md`, `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: [REVIEW-M02](reviews/REVIEW-M02.md) (the findings named), the module file, STYLE-GUIDE; the lab test named when a Lab tag changes.
- Acceptance: §4 Mental model has an analogy; the 12 Misconceptions have an origin clause; §5 has a Version notes callout (JEP 269 URL in SOURCES.md 02); §8 L1422 carries `[Deprecated since Java 9 — use valueOf]` (never "for removal"); flashcard 2 agrees with Q02.06; L663 has a "because"; L550–554 table tagged; the four callouts moved before Best practices; Standard checks rows 5 and 6 pass (02 flags none).
- Done by: S20261116-0839-claudecode (claude-opus-5-5, main session)

### FIX-M02-08 · S · TREEIFY off-by-one and two garbled sentences
- Status: `done` · Deps: REVIEW-M02 · needs: none · Source: REVIEW-M02 findings 16, 17
- Files touched: `modules/02-java-equality-immutability-records.md`, `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: [REVIEW-M02](reviews/REVIEW-M02.md) (the findings named), the module file, STYLE-GUIDE; the lab test named when a Lab tag changes.
- Acceptance: `HashMap.putVal` in JDK 25 `src.zip` read first (if it treeifies at the 8th node, reject finding 16 in REVIEW-M02); §2 tree-bin sentence corrected (after FIX-M02-06 if that ran first); Q02.08 L1704 and Q02.15 L1980 reworded; Standard checks rows 5 and 6 pass (02 flags none).
- Done by: S20261116-0839-claudecode (claude-opus-5-5, main session)

### FIX-M02-09 · S · Valhalla explanation kept, with the "not in an LTS" caveat
- Status: `done` · Deps: none · needs: none · Source: Jorge, 2026-11-28 (SYLLABUS §9 decision 22 follow-up)
- Files touched: `modules/02-java-equality-immutability-records.md` (§8 How it actually works, one paragraph added), `SOURCES.md` (02 block, if a URL is new), `SYLLABUS.md` (decision 22 effects), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: Jorge's instruction ("Deja la explicación pero matiza que entenderlas es un conocimiento ingenieril importante pero que no es una feature que sea útil en producción de manera segura ya que no está en una release LTS"); 02 §8; JEP 12.
- Acceptance: the Valhalla paragraph is unchanged; a new paragraph right after it says value classes are worth understanding but not for production use, with the reasons (preview impermanence and release pinning per JEP 12, no LTS release) and links to 07 §1 and decision 22; every URL in the 02 block of SOURCES.md; `check-links --planned` exit 0.
- Done by: S20261128-0602-claudecode-cloud (interactive follow-up, main session)

### PLAN-M03 · M
- Status: `done` · Deps: G1 (ticked), REVIEW-M02 fixes done · needs: none
- Files touched: `_meta/modules/M03.md`, `modules/03-java-generics.md` (skeleton with `<!-- TASK: <ID> -->` regions, STYLE-GUIDE §2.4), `labs/java-language/**` (package `dev.interview.javalanguage.m03`: one smoke test), `_meta/TASKS.md` (append SEC, QB, EX, CLOSE tasks), `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: RUN.md §9; SYLLABUS §1 row 03, §4 module 03 checklist (and its delegated boundaries), §5, §9; STYLE-GUIDE; [QUALITY-BAR](QUALITY-BAR.md); ledger rows targeting 03; `labs/java-language/`; the `### Q` headings of modules 01, 02 and 17; [M02](modules/M02.md) as the shape reference.
- Acceptance: the RUN.md §9 outputs 1 to 4; breadth gate (every SYLLABUS 03 checkbox and every ledger row targeting 03 has a section, a question or a recorded reason); the skeleton has every heading and anchor; Standard checks rows 3 (no Docker needed), 4, 5, 6 pass for `java-language`; SEC, QB, EX, CLOSE tasks appended with inputs, files, `needs:` and acceptance.
- Done by: S20261116-0839-claudecode (claude-opus-5-5, main session; smoke test by java-workflow: java-orchestrator planned, test written by the main session through the shell, java-reviewer PASS with 3 MINOR)

Appended by PLAN-M03 (S20261116-0839-claudecode). Plan: [M03](modules/M03.md). Shared rules for every task below: write only inside the task's own `<!-- TASK: <ID> -->` region(s) of `modules/03-java-generics.md`, in one edit at the end; lab paths are under `labs/java-language/src/{main,test}/java/dev/interview/javalanguage/m03/` (main and test mirror each other); `m01.support.OutputCapture` and `m01.support.InMemoryCompiler` are read-only; R2 tests assert diagnostic keys, never message text; `SOURCES.md` under a "03 java-generics" heading for every new URL; `VERSIONS.md` only to add a Java feature-status row the task verified; `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md` for bookkeeping. No task needs Docker or vision. Java 25 final features only (no `--enable-preview`). No dependency is added (spring-core 7.0.10 is already on the test classpath; Jackson is cited, not run). Every task that writes Java follows the java-workflow skill.

### SEC-M03-01 · M · §1 Why generics: compile-time safety and raw types
- Status: `done` · Deps: none · needs: none
- Files touched: `modules/03-java-generics.md` (region `SEC-M03-01`), lab `m03/s01/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M03](modules/M03.md) §1 (lab design) and §4 entry §1; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §1 (M03 §3).
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M03 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; about the word budget of M03 §4 (advisory), no filler; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261116-1747-claudecode, claude-fable-5-2 (java-workflow: orchestrator and reviewer on sonnet, PASS in round 2)

### SEC-M03-02 · M · §2 Generic types, generic methods and type inference
- Status: `done` · Deps: none · needs: none
- Files touched: `modules/03-java-generics.md` (region `SEC-M03-02`), lab `m03/s02/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M03](modules/M03.md) §1 (lab design) and §4 entry §2; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §2 (M03 §3).
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M03 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; about the word budget of M03 §4 (advisory), no filler; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261116-1747-claudecode, claude-fable-5-2 (java-workflow: orchestrator and reviewer on sonnet, PASS in round 1)

### SEC-M03-03 · M · §3 Bounded type parameters
- Status: `done` · Deps: none · needs: none
- Files touched: `modules/03-java-generics.md` (region `SEC-M03-03`), lab `m03/s03/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M03](modules/M03.md) §1 (lab design) and §4 entry §3; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §3 (M03 §3).
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M03 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; about the word budget of M03 §4 (advisory), no filler; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261116-1747-claudecode, claude-fable-5-2 (java-workflow: orchestrator and reviewer on sonnet, PASS in round 1)

### SEC-M03-04 · M · §4 Wildcards, PECS and variance
- Status: `done` · Deps: none · needs: none
- Files touched: `modules/03-java-generics.md` (region `SEC-M03-04`), lab `m03/s04/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M03](modules/M03.md) §1 (lab design) and §4 entry §4; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §4 (M03 §3).
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M03 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; about the word budget of M03 §4 (advisory), no filler; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261116-1747-claudecode, claude-fable-5-2 (java-workflow: orchestrator and reviewer on sonnet, PASS in round 2)

### SEC-M03-05 · M · §5 Type erasure and bridge methods
- Status: `done` · Deps: SEC-M03-01 · needs: none
- Files touched: `modules/03-java-generics.md` (region `SEC-M03-05`), lab `m03/s05/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M03](modules/M03.md) §1 (lab design) and §4 entry §5; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §5 (M03 §3).
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M03 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; about the word budget of M03 §4 (advisory), no filler; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261117-0826-claudecode, claude-fable-5-2 (java-workflow: orchestrator and reviewer on sonnet, tests and code by the main session through the shell, PASS in round 1)

### SEC-M03-06 · M · §6 Reifiable types, generic arrays and heap pollution
- Status: `done` · Deps: SEC-M03-05 · needs: none
- Files touched: `modules/03-java-generics.md` (region `SEC-M03-06`), lab `m03/s06/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M03](modules/M03.md) §1 (lab design) and §4 entry §6; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §6 (M03 §3).
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M03 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; about the word budget of M03 §4 (advisory), no filler; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261117-0826-claudecode, claude-fable-5-2 (java-workflow: orchestrator and reviewer on sonnet, tests and code by the main session through the shell, PASS in round 1)

### SEC-M03-07 · M · §7 Capturing types at run time: class tokens and super type tokens
- Status: `done` · Deps: SEC-M03-05 · needs: none
- Files touched: `modules/03-java-generics.md` (region `SEC-M03-07`), lab `m03/s07/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M03](modules/M03.md) §1 (lab design) and §4 entry §7; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §7 (M03 §3).
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M03 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; about the word budget of M03 §4 (advisory), no filler; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261117-0826-claudecode, claude-fable-5-2 (java-workflow: orchestrator and reviewer on sonnet, tests and code by the main session through the shell, PASS in round 2)

### SEC-M03-08 · M · §8 Reading generic signatures in the JDK
- Status: `done` · Deps: SEC-M03-03, SEC-M03-04 · needs: none
- Files touched: `modules/03-java-generics.md` (region `SEC-M03-08`), lab `m03/s08/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M03](modules/M03.md) §1 (lab design) and §4 entry §8; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §8 (M03 §3).
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M03 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; about the word budget of M03 §4 (advisory), no filler; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261120-0358-claudecode-cloud (claude-opus-5-5; written and tested in the main session, tests first, no java-workflow skill in this harness)

### QB-M03-01 · M · Q03.01–Q03.08
- Status: `done` · Deps: SEC-M03-01, -02, -03 · needs: none
- Files touched: `modules/03-java-generics.md` (region `QB-M03-01`), lab `m03/outputs/**` (main `Q03_mm` classes and their tests), `SOURCES.md`
- Inputs: [M03](modules/M03.md) §5 rows Q03.01–Q03.08 and §3; STYLE-GUIDE §5, §7.3–7.5; [QUALITY-BAR](QUALITY-BAR.md) C, D; the sections each question drills.
- Acceptance: each question keeps the skeleton's anchor and heading, has a `<!-- ledger: … -->` line where M03 §5 lists rows, and all five answer parts (QUALITY-BAR D1); every `Output` answer asserted by a test whose `@DisplayName` starts with its ID (compile-time ones through `InMemoryCompiler`, by diagnostic key); Production scenario answers follow D9 and do not repeat a section callout; follow-ups answered; ~220 words per question on average (advisory); Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261120-0358-claudecode-cloud (claude-opus-5-5; written and tested in the main session, tests first, no java-workflow skill in this harness)

### QB-M03-02 · M · Q03.09–Q03.16
- Status: `done` · Deps: SEC-M03-04, -05 · needs: none
- Files touched: `modules/03-java-generics.md` (region `QB-M03-02`), lab `m03/outputs/**` (main `Q03_mm` classes and their tests), `SOURCES.md`
- Inputs: [M03](modules/M03.md) §5 rows Q03.09–Q03.16 and §3; STYLE-GUIDE §5, §7.3–7.5; [QUALITY-BAR](QUALITY-BAR.md) C, D; the sections each question drills.
- Acceptance: each question keeps the skeleton's anchor and heading, has a `<!-- ledger: … -->` line where M03 §5 lists rows, and all five answer parts (QUALITY-BAR D1); every `Output` answer asserted by a test whose `@DisplayName` starts with its ID (compile-time ones through `InMemoryCompiler`, by diagnostic key); Production scenario answers follow D9 and do not repeat a section callout; follow-ups answered; ~220 words per question on average (advisory); Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261120-0358-claudecode-cloud (claude-opus-5-5; written and tested in the main session, tests first, no java-workflow skill in this harness)

### QB-M03-03 · M · Q03.17–Q03.23
- Status: `done` · Deps: SEC-M03-05, -06, -07, -08 · needs: none
- Files touched: `modules/03-java-generics.md` (region `QB-M03-03`), lab `m03/outputs/**` (main `Q03_mm` classes and their tests), `SOURCES.md`
- Inputs: [M03](modules/M03.md) §5 rows Q03.17–Q03.23 and §3; STYLE-GUIDE §5, §7.3–7.5; [QUALITY-BAR](QUALITY-BAR.md) C, D; the sections each question drills.
- Acceptance: each question keeps the skeleton's anchor and heading, has a `<!-- ledger: … -->` line where M03 §5 lists rows, and all five answer parts (QUALITY-BAR D1); every `Output` answer asserted by a test whose `@DisplayName` starts with its ID (compile-time ones through `InMemoryCompiler`, by diagnostic key); Production scenario answers follow D9 and do not repeat a section callout; follow-ups answered; ~220 words per question on average (advisory); Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261120-0358-claudecode-cloud (claude-opus-5-5; written and tested in the main session, tests first, no java-workflow skill in this harness)

### EX-M03-01 · M · Ex03.1 · A type-safe heterogeneous container
- Status: `done` · Deps: SEC-M03-02, SEC-M03-05, SEC-M03-07 · needs: none
- Files touched: `modules/03-java-generics.md` (region `EX-M03-01`), lab `m03/ex1/**` (main: starting code if any, and the solution; test: one test per criterion), `SOURCES.md`
- Inputs: [M03](modules/M03.md) §6 row Ex03.1; STYLE-GUIDE §7.1, §8.1; [QUALITY-BAR](QUALITY-BAR.md) E; the sections it uses.
- Acceptance: QUALITY-BAR E1 anatomy; every M03 §6 criterion has a test `@DisplayName("Ex03.1 · …")` and every such test maps to a criterion (E2); the solution follows STYLE-GUIDE §7.1 (E4); ~330 words of prose; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261120-0602-claudecode-cloud (claude-opus-5-5)

### EX-M03-02 · M · Ex03.2 · Generic utilities with the right bounds and wildcards
- Status: `done` · Deps: SEC-M03-03, SEC-M03-04 · needs: none
- Files touched: `modules/03-java-generics.md` (region `EX-M03-02`), lab `m03/ex2/**` (main: starting code if any, and the solution; test: one test per criterion), `SOURCES.md`
- Inputs: [M03](modules/M03.md) §6 row Ex03.2; STYLE-GUIDE §7.1, §8.1; [QUALITY-BAR](QUALITY-BAR.md) E; the sections it uses.
- Acceptance: QUALITY-BAR E1 anatomy; every M03 §6 criterion has a test `@DisplayName("Ex03.2 · …")` and every such test maps to a criterion (E2); the solution follows STYLE-GUIDE §7.1 (E4); ~330 words of prose; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261120-0602-claudecode-cloud (claude-opus-5-5)

### EX-M03-03 · M · Ex03.3 · A super type token from scratch
- Status: `done` · Deps: SEC-M03-05, SEC-M03-07 · needs: none
- Files touched: `modules/03-java-generics.md` (region `EX-M03-03`), lab `m03/ex3/**` (main: starting code if any, and the solution; test: one test per criterion), `SOURCES.md`
- Inputs: [M03](modules/M03.md) §6 row Ex03.3; STYLE-GUIDE §7.1, §8.1; [QUALITY-BAR](QUALITY-BAR.md) E; the sections it uses.
- Acceptance: QUALITY-BAR E1 anatomy; every M03 §6 criterion has a test `@DisplayName("Ex03.3 · …")` and every such test maps to a criterion (E2); the solution follows STYLE-GUIDE §7.1 (E4); ~330 words of prose; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261120-0602-claudecode-cloud (claude-opus-5-5)

### QB-M03-04 · M · Q03.24 (Trade-off, added by SYLLABUS §9 decision 20)
- Status: `done` · Deps: EX-M03-01, EX-M03-03 · needs: none
- Files touched: `modules/03-java-generics.md` (new question Q03.24 after Q03.23), `labs/java-language/src/main/java/dev/interview/javalanguage/m03/outputs/Q03_24.java` (new), `labs/java-language/src/test/java/dev/interview/javalanguage/m03/outputs/Q03OutputsTest.java`, `_meta/modules/M03.md` (§5 row and type-mix line), `SYLLABUS.md` (§9 decision 20)
- Inputs: [M03](modules/M03.md) §5; STYLE-GUIDE §5; QUALITY-BAR D; Exercises 03.1 and 03.3.
- Acceptance: five answer parts, two answered follow-ups and a trap; every behavioral claim asserted by a `Q03.24 · …` test; module-stats row 03 shows `Trade-off`; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261120-0602-claudecode-cloud (claude-opus-5-5)

### CLOSE-M03 · M
- Status: `done` · Deps: every SEC, QB and EX task of M03 · needs: none
- Files touched: `modules/03-java-generics.md` (the three `CLOSE-M03` regions: Summary, Check your understanding, Connections), `PROGRESS.md` (row 03), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md` (no ledger row has 03 as primary target, M03 §3, so no ledger status changes)
- Inputs: the whole module; [M03](modules/M03.md) §2, §3; STYLE-GUIDE §2.3, §9; [QUALITY-BAR](QUALITY-BAR.md) (all items).
- Acceptance: QUALITY-BAR F1–F4 and every other item checked with its command, one line per item in the LOG; `grep -c 'TASK:' modules/03-java-generics.md` prints 0; Standard checks row 8 (full build, `-DexcludedGroups=docker` if Docker is absent) plus rows 4, 5, 6; module-stats row 03 has no flag.
- Done by: S20261120-0602-claudecode-cloud (claude-opus-5-5)

### REVIEW-M03 · L
- Status: `done` · Deps: CLOSE-M03 · needs: none
- Files touched: `_meta/reviews/REVIEW-M03.md`, `_meta/TASKS.md` (FIX tasks), `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: RUN.md §4 (independent review); the module file; [M03](modules/M03.md); STYLE-GUIDE; [QUALITY-BAR](QUALITY-BAR.md).
- Acceptance: run in a session different from every `Done by` of M03's tasks, or by a fresh read-only subagent given only the module path, QUALITY-BAR, STYLE-GUIDE and M03; every finding has a severity, location and fix, and becomes a FIX task or a recorded rejection. Re-check B13 (CLOSE-M03 accepted 0 `**Security:**` items on the plan's "Security: none specific") and G1 (prose 24,711 against the 18,000 advisory target).
- Done by: S20261120-1201-claudecode-cloud (fresh read-only general-purpose subagent on sonnet, a model that wrote none of M03; verdict transcribed by the main session into [REVIEW-M03](reviews/REVIEW-M03.md): CHANGES_REQUIRED, 0 BLOCKER · 3 MAJOR · 15 MINOR · 6 NIT → FIX-M03-01..06)

### FIX-M03-01 · S · Factual accuracy and wording
- Status: `done` · Deps: REVIEW-M03 · needs: none · Source: REVIEW-M03 Group A findings 1–7
- Files touched: `modules/03-java-generics.md`, `labs/java-language/src/test/java/dev/interview/javalanguage/m03/` (only the test classes named), `SOURCES.md`, `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: [REVIEW-M03](reviews/REVIEW-M03.md) (the findings named; its main-session notes), the module file, STYLE-GUIDE; the lab test named when a Lab tag changes. Line numbers in the review predate every FIX: locate by quoted text.
- Acceptance: A1 confirmed (JLS §15.9.5 or a test that two evaluations at one site share `getClass()`) then L1146 and the Q03.22 follow-up reworded; A2 and A3 reworded; A4: JLS 25 §9.6.4.7/§8.4.1 read (or, if unreachable through the proxy, the claim rewritten on the `src.zip` basis the review gives); A5: test added and tagged, or the sentence replaced by a JEP 394 citation; A6 reworded; A7: group IDs and versions checked against `labs/pom.xml` and VERSIONS.md, text corrected only if they differ; a finding the source contradicts is rejected in REVIEW-M03 and the text left unchanged; row 3 `java-language` passes if a test changed (row 4 first); rows 5 and 6 pass (03 flags none).
- Done by: S20261120-1201-claudecode-cloud (claude-opus-5-5, main session)

### FIX-M03-02 · M · Basis tags, snippet kinds and lab claims
- Status: `done` · Deps: REVIEW-M03 · needs: none · Source: REVIEW-M03 Group B findings 1–5
- Files touched: `modules/03-java-generics.md`, `labs/java-language/src/test/java/dev/interview/javalanguage/m03/` (only the test classes named), `labs/java-language/src/main/java/dev/interview/javalanguage/m03/outputs/` (only if Q03.24 needs a lab class), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: [REVIEW-M03](reviews/REVIEW-M03.md) (the findings named; its main-session notes), the module file, STYLE-GUIDE; the lab test named when a Lab tag changes. Line numbers in the review predate every FIX: locate by quoted text.
- Acceptance: the three Excerpts are whole members or statement-only, and match their files in order; the Q03.24 typed-key claims have a named test (`Q03.24 · …`) and tag, or are marked design reasoning; the `@SafeVarargs` no-warning claim carries `[Src: JDK 25, java.lang.SafeVarargs]` or a compile test; Q03.20 and Q03.15 follow-up claims asserted or tagged; tests first, red logged; rows 3, 4, 5, 6 pass (03 flags none).
- Done by: S20261120-1201-claudecode-cloud (claude-opus-5-5, main session)

### FIX-M03-03 · M · Checklist misses: steps, analogies, version notes, security, terms
- Status: `done` · Deps: REVIEW-M03 · needs: none · Source: REVIEW-M03 Group C findings 1–5
- Files touched: `modules/03-java-generics.md`, `SOURCES.md`, `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: [REVIEW-M03](reviews/REVIEW-M03.md) (the findings named; its main-session notes), the module file, STYLE-GUIDE; the lab test named when a Lab tag changes. Line numbers in the review predate every FIX: locate by quoted text.
- Acceptance: approach plus numbered steps before the Code of §5–§8; analogies in §5 and §7 Mental model; §6 Version notes callout placed per STYLE-GUIDE §2.2, §5 L872 marker, JEP 286 marker only at its first §2 mention; one §7 `**Security:**` item whose basis (OWASP or Jackson docs) is read and its URL added to SOURCES.md "## 03" — if neither is reachable, an UNVERIFIED item and a VERIFY task are added instead of an untagged claim; the three terms defined; rows 5 and 6 pass (03 flags none, B13 ≥ 1).
- Done by: S20261120-1201-claudecode-cloud (claude-opus-5-5, main session)

### FIX-M03-04 · M · Readability: questions re-teaching sections and facts repeated
- Status: `done` · Deps: REVIEW-M03 · needs: none · Source: REVIEW-M03 Group G findings 1, 2
- Files touched: `modules/03-java-generics.md`, `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: [REVIEW-M03](reviews/REVIEW-M03.md) (the findings named; its main-session notes), the module file, STYLE-GUIDE; the lab test named when a Lab tag changes. Line numbers in the review predate every FIX: locate by quoted text.
- Acceptance: (rewritten 2026-11-20 for SYLLABUS §9 decision 21: no length target, word count is never the goal) each question pair named in G1 answers its question and links its section for the mechanism, cutting only what the reader would read twice; each fact listed in G2 is introduced once with its tag and referred to elsewhere, unless repeating it in a self-contained answer makes that answer easier to follow (keep it then, one clause, and log why); nothing is cut that a reader needs to follow the text; no anchor, tag type or Output answer lost (row 5; tag counts logged before and after); rows 5 and 6 pass (03 flags none).
- Done by: S20261120-1801-claudecode-cloud (claude-opus-5-5, main session)

### FIX-M03-05 · S · Readability: pre-narrated scenarios and small repeats
- Status: `done` · Deps: REVIEW-M03, FIX-M03-04 · needs: none · Source: REVIEW-M03 Group G findings 3, 4
- Files touched: `modules/03-java-generics.md`, `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: [REVIEW-M03](reviews/REVIEW-M03.md) (the findings named; its main-session notes), the module file, STYLE-GUIDE; the lab test named when a Lab tag changes. Line numbers in the review predate every FIX: locate by quoted text.
- Acceptance: (rewritten 2026-11-20 for decision 21) the §4, §5, §6, §7 passages named in G3 keep one sentence plus a link where the full retelling would be read twice, and the callouts keep their unique diagnosis; the G4 repeats cut to one statement and a link where that reads better; no length goal; rows 5 and 6 pass (03 flags none). Runs after FIX-M03-04.
- Done by: S20261120-1801-claudecode-cloud (claude-opus-5-5, main session)

### FIX-M03-06 · S · Nits: section links, §6 opening, drill list, Applies-to
- Status: `done` · Deps: REVIEW-M03 · needs: none · Source: REVIEW-M03 Group N findings 1–4 (5 accepted as optional, no change)
- Files touched: `modules/03-java-generics.md`, `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: [REVIEW-M03](reviews/REVIEW-M03.md) (the findings named; its main-session notes), the module file, STYLE-GUIDE; the lab test named when a Lab tag changes. Line numbers in the review predate every FIX: locate by quoted text.
- Acceptance: the plain "§n" references linked; §6 "The problem it solves" opens on the `snapshot()` crash; Q03.24 in §7's drill list; Applies-to names Spring Boot 4.1.2 for §7 only if VERSIONS.md lists it; rows 5 and 6 pass (03 flags none).
- Done by: S20261120-1201-claudecode-cloud (claude-opus-5-5, main session)

### PLAN-M04 · M
- Status: `done` · Deps: G1 (ticked), REVIEW-M03 fixes done · needs: none
- Files touched: `_meta/modules/M04.md`, `modules/04-java-collections-internals.md` (skeleton with `<!-- TASK: <ID> -->` regions, STYLE-GUIDE §2.4), `labs/java-language/**` (package `dev.interview.javalanguage.m04`: one smoke test), `_meta/TASKS.md` (append SEC, QB, EX, CLOSE tasks), `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: RUN.md §9; SYLLABUS §1 row 04, §4 module 04 checklist (and its delegated boundaries); STYLE-GUIDE; [QUALITY-BAR](QUALITY-BAR.md); ledger rows targeting 04; `labs/java-language/`; the `### Q` headings of modules 01, 02, 03 and 17; [M03](modules/M03.md) as the shape reference.
- Acceptance: the RUN.md §9 outputs 1 to 4; breadth gate (every SYLLABUS 04 checkbox and every ledger row targeting 04 has a section, a question or a recorded reason); the skeleton has every heading and anchor; Standard checks rows 3 (no Docker needed), 4, 5, 6 pass for `java-language`; SEC, QB, EX, CLOSE tasks appended with inputs, files, `needs:` and acceptance.
- Done by: S20261120-1801-claudecode-cloud (claude-opus-5-5, main session; smoke test written and run in the main session, no java-workflow skill in this harness)

Appended by PLAN-M04 (S20261120-1801-claudecode-cloud). Plan: [M04](modules/M04.md). Shared rules for every task below: write only inside the task's own `<!-- TASK: <ID> -->` region(s) of `modules/04-java-collections-internals.md`, in one edit at the end; lab paths are under `labs/java-language/src/{main,test}/java/dev/interview/javalanguage/m04/` (main and test mirror each other); `m01.support.OutputCapture` and `m01.support.InMemoryCompiler` are read-only; R2 tests assert diagnostic keys, never message text; R3 (private `java.util` state) only through a child JVM with `--add-opens` or not at all (M04 §1; never in the module's surefire `argLine`); no test asserts `HashMap` iteration order, a data-race outcome, GC timing or elapsed time; `SOURCES.md` under a "04 java-collections-internals" heading for every new URL; `VERSIONS.md` only to add a Java feature-status row the task verified; `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md` for bookkeeping. No task needs Docker or vision. Java 25 final features only. No dependency is added. No length target (SYLLABUS §9 decision 21). Every task that writes Java follows the java-workflow skill where the harness has it; otherwise tests first in the main session.

### SEC-M04-01 · M · §1 The Collections Framework: interfaces, contracts and sequenced collections
- Status: `done` · Deps: none · needs: none
- Files touched: `modules/04-java-collections-internals.md` (region `SEC-M04-01`), lab `m04/s01/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M04](modules/M04.md) §1 (lab design), §2 (boundaries) and §4 entry §1; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §1 (M04 §3); src.zip for JDK sources.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M04 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M04 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261120-1801-claudecode-cloud (claude-opus-5-5; main session, tests first, no java-workflow skill in this harness)

### SEC-M04-02 · M · §2 Lists: `ArrayList`, `LinkedList` and the legacy `Vector` and `Stack`
- Status: `done` · Deps: SEC-M04-01 · needs: none
- Files touched: `modules/04-java-collections-internals.md` (region `SEC-M04-02`), lab `m04/s02/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M04](modules/M04.md) §1 (lab design), §2 (boundaries) and §4 entry §2; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §2 (M04 §3); src.zip for JDK sources.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M04 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M04 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261120-1801-claudecode-cloud (claude-opus-5-5; main session, tests first, no java-workflow skill in this harness)

### SEC-M04-03 · M · §3 `HashMap` internals
- Status: `done` · Deps: SEC-M04-02 · needs: none
- Files touched: `modules/04-java-collections-internals.md` (region `SEC-M04-03`), lab `m04/s03/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M04](modules/M04.md) §1 (lab design), §2 (boundaries) and §4 entry §3; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §3 (M04 §3); src.zip for JDK sources.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M04 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M04 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261121-0002-claudecode-cloud (claude-opus-5-5; main session, tests first, no java-workflow skill in this harness)

### SEC-M04-04 · M · §4 Ordered and special-purpose maps
- Status: `done` · Deps: SEC-M04-03 · needs: none
- Files touched: `modules/04-java-collections-internals.md` (region `SEC-M04-04`), lab `m04/s04/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M04](modules/M04.md) §1 (lab design), §2 (boundaries) and §4 entry §4; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §4 (M04 §3); src.zip for JDK sources.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M04 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M04 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261121-0002-claudecode-cloud (claude-opus-5-5; main session, tests first, no java-workflow skill in this harness)

### SEC-M04-05 · M · §5 Sets: views of maps
- Status: `done` · Deps: SEC-M04-04 · needs: none
- Files touched: `modules/04-java-collections-internals.md` (region `SEC-M04-05`), lab `m04/s05/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M04](modules/M04.md) §1 (lab design), §2 (boundaries) and §4 entry §5; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §5 (M04 §3); src.zip for JDK sources.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M04 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M04 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261121-0002-claudecode-cloud (claude-opus-5-5; main session, tests first, no java-workflow skill in this harness)

### SEC-M04-06 · M · §6 Queues and deques: `ArrayDeque` and `PriorityQueue`
- Status: `done` · Deps: SEC-M04-05 · needs: none
- Files touched: `modules/04-java-collections-internals.md` (region `SEC-M04-06`), lab `m04/s06/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M04](modules/M04.md) §1 (lab design), §2 (boundaries) and §4 entry §6; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §6 (M04 §3); src.zip for JDK sources.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M04 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M04 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261121-0601-claudecode-cloud (claude-opus-5-5, written in the main session, tests first)

### SEC-M04-07 · M · §7 Iterators: fail-fast, weakly consistent and snapshot
- Status: `done` · Deps: SEC-M04-06 · needs: none
- Files touched: `modules/04-java-collections-internals.md` (region `SEC-M04-07`), lab `m04/s07/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M04](modules/M04.md) §1 (lab design), §2 (boundaries) and §4 entry §7; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §7 (M04 §3); src.zip for JDK sources.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M04 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M04 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261121-0601-claudecode-cloud (claude-opus-5-5, written in the main session, tests first)

### SEC-M04-08 · M · §8 Immutable, unmodifiable and fixed-size lists
- Status: `done` · Deps: SEC-M04-07 · needs: none
- Files touched: `modules/04-java-collections-internals.md` (region `SEC-M04-08`), lab `m04/s08/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M04](modules/M04.md) §1 (lab design), §2 (boundaries) and §4 entry §8; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §8 (M04 §3); src.zip for JDK sources.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M04 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M04 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261121-0901-claudecode-cloud (claude-opus-5-5, written in the main session, tests first)

### SEC-M04-09 · M · §9 Utilities, sorting and collection equality
- Status: `done` · Deps: SEC-M04-08 · needs: none
- Files touched: `modules/04-java-collections-internals.md` (region `SEC-M04-09`), lab `m04/s09/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M04](modules/M04.md) §1 (lab design), §2 (boundaries) and §4 entry §9; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §9 (M04 §3); src.zip for JDK sources.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M04 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M04 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261121-0901-claudecode-cloud (claude-opus-5-5, written in the main session, tests first)

### SEC-M04-10 · M · §10 Choosing a collection: complexity, memory and workload
- Status: `done` · Deps: SEC-M04-09 · needs: none
- Files touched: `modules/04-java-collections-internals.md` (region `SEC-M04-10`), lab `m04/s10/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M04](modules/M04.md) §1 (lab design), §2 (boundaries) and §4 entry §10; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §10 (M04 §3); src.zip for JDK sources.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M04 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M04 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261121-1201-claudecode-cloud (claude-opus-5-5)

### QB-M04-01 · M · Q04.01–Q04.08
- Status: `done` · Deps: SEC-M04-01, -02 · needs: none
- Files touched: `modules/04-java-collections-internals.md` (region `QB-M04-01`), lab `m04/outputs/**` (main `Q04_mm` classes and their tests), `SOURCES.md`
- Inputs: [M04](modules/M04.md) §5 rows Q04.01–Q04.08 and §3; STYLE-GUIDE §5, §7.3–7.5; [QUALITY-BAR](QUALITY-BAR.md) C, D; the sections each question drills.
- Acceptance: each question keeps the skeleton's anchor and heading, has a `<!-- ledger: … -->` line where M04 §5 lists rows (and fixes the source errors M04 §3 lists), and all five answer parts (QUALITY-BAR D1); every `Output` answer asserted by a test whose `@DisplayName` starts with its ID; Production scenario answers follow D9 and do not repeat a section callout; each answer answers its question and links its section for the mechanism (no re-teaching, REVIEW-M03 G1); follow-ups answered; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261121-1201-claudecode-cloud (claude-opus-5-5)

### QB-M04-02 · M · Q04.09–Q04.16
- Status: `done` · Deps: SEC-M04-03, -04 · needs: none
- Files touched: `modules/04-java-collections-internals.md` (region `QB-M04-02`), lab `m04/outputs/**` (main `Q04_mm` classes and their tests), `SOURCES.md`
- Inputs: [M04](modules/M04.md) §5 rows Q04.09–Q04.16 and §3; STYLE-GUIDE §5, §7.3–7.5; [QUALITY-BAR](QUALITY-BAR.md) C, D; the sections each question drills.
- Acceptance: each question keeps the skeleton's anchor and heading, has a `<!-- ledger: … -->` line where M04 §5 lists rows (and fixes the source errors M04 §3 lists), and all five answer parts (QUALITY-BAR D1); every `Output` answer asserted by a test whose `@DisplayName` starts with its ID; Production scenario answers follow D9 and do not repeat a section callout; each answer answers its question and links its section for the mechanism (no re-teaching, REVIEW-M03 G1); follow-ups answered; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261121-1501-claudecode-cloud (claude-opus-5-5)

### QB-M04-03 · M · Q04.17–Q04.24
- Status: `done` · Deps: SEC-M04-04, -05, -06, -07 · needs: none
- Files touched: `modules/04-java-collections-internals.md` (region `QB-M04-03`), lab `m04/outputs/**` (main `Q04_mm` classes and their tests), `SOURCES.md`
- Inputs: [M04](modules/M04.md) §5 rows Q04.17–Q04.24 and §3; STYLE-GUIDE §5, §7.3–7.5; [QUALITY-BAR](QUALITY-BAR.md) C, D; the sections each question drills.
- Acceptance: each question keeps the skeleton's anchor and heading, has a `<!-- ledger: … -->` line where M04 §5 lists rows (and fixes the source errors M04 §3 lists), and all five answer parts (QUALITY-BAR D1); every `Output` answer asserted by a test whose `@DisplayName` starts with its ID; Production scenario answers follow D9 and do not repeat a section callout; each answer answers its question and links its section for the mechanism (no re-teaching, REVIEW-M03 G1); follow-ups answered; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261121-1501-claudecode-cloud (claude-opus-5-5)

### QB-M04-04 · M · Q04.25–Q04.32
- Status: `done` · Deps: SEC-M04-07, -08, -09, -10 · needs: none
- Files touched: `modules/04-java-collections-internals.md` (region `QB-M04-04`), lab `m04/outputs/**` (main `Q04_mm` classes and their tests), `SOURCES.md`
- Inputs: [M04](modules/M04.md) §5 rows Q04.25–Q04.32 and §3; STYLE-GUIDE §5, §7.3–7.5; [QUALITY-BAR](QUALITY-BAR.md) C, D; the sections each question drills.
- Acceptance: each question keeps the skeleton's anchor and heading, has a `<!-- ledger: … -->` line where M04 §5 lists rows (and fixes the source errors M04 §3 lists), and all five answer parts (QUALITY-BAR D1); every `Output` answer asserted by a test whose `@DisplayName` starts with its ID; Production scenario answers follow D9 and do not repeat a section callout; each answer answers its question and links its section for the mechanism (no re-teaching, REVIEW-M03 G1); follow-ups answered; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261121-1801-claudecode-cloud (claude-opus-5-5)

### EX-M04-01 · M · Ex04.1 · A bounded LRU cache on `LinkedHashMap`
- Status: `done` · Deps: SEC-M04-01, SEC-M04-04 · needs: none
- Files touched: `modules/04-java-collections-internals.md` (region `EX-M04-01`), lab `m04/ex1/**` (main: starting code if any, and the solution; test: one test per criterion), `SOURCES.md`
- Inputs: [M04](modules/M04.md) §6 row Ex04.1; STYLE-GUIDE §7.1, §8.1; [QUALITY-BAR](QUALITY-BAR.md) E; the sections it uses.
- Acceptance: QUALITY-BAR E1 anatomy; every M04 §6 criterion has a test `@DisplayName("Ex04.1 · …")` and every such test maps to a criterion (E2); the solution follows STYLE-GUIDE §7.1 (E4); Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261121-1801-claudecode-cloud (claude-opus-5-5)

### EX-M04-02 · M · Ex04.2 · A minimal hash map: buckets, spreading and resize
- Status: `done` · Deps: SEC-M04-03 · needs: none
- Files touched: `modules/04-java-collections-internals.md` (region `EX-M04-02`), lab `m04/ex2/**` (main: starting code if any, and the solution; test: one test per criterion), `SOURCES.md`
- Inputs: [M04](modules/M04.md) §6 row Ex04.2; STYLE-GUIDE §7.1, §8.1; [QUALITY-BAR](QUALITY-BAR.md) E; the sections it uses.
- Acceptance: QUALITY-BAR E1 anatomy; every M04 §6 criterion has a test `@DisplayName("Ex04.2 · …")` and every such test maps to a criterion (E2); the solution follows STYLE-GUIDE §7.1 (E4); Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261121-2101-claudecode-cloud (claude-opus-5-5)

### EX-M04-03 · M · Ex04.3 · A fail-fast iterator for a growable array list
- Status: `done` · Deps: SEC-M04-02, SEC-M04-07 · needs: none
- Files touched: `modules/04-java-collections-internals.md` (region `EX-M04-03`), lab `m04/ex3/**` (main: starting code if any, and the solution; test: one test per criterion), `SOURCES.md`
- Inputs: [M04](modules/M04.md) §6 row Ex04.3; STYLE-GUIDE §7.1, §8.1; [QUALITY-BAR](QUALITY-BAR.md) E; the sections it uses.
- Acceptance: QUALITY-BAR E1 anatomy; every M04 §6 criterion has a test `@DisplayName("Ex04.3 · …")` and every such test maps to a criterion (E2); the solution follows STYLE-GUIDE §7.1 (E4); Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261121-2101-claudecode-cloud (claude-opus-5-5)

### CLOSE-M04 · M
- Status: `done` · Deps: every SEC, QB and EX task of M04 · needs: none
- Files touched: `modules/04-java-collections-internals.md` (the three `CLOSE-M04` regions: Summary, Check your understanding, Connections), `PROGRESS.md` (row 04), `_meta/sources/*.md` (status `written` for every primary row of M04 §3), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: the whole module; [M04](modules/M04.md) §2, §3; STYLE-GUIDE §2.3, §9; [QUALITY-BAR](QUALITY-BAR.md) (all items).
- Acceptance: QUALITY-BAR F1–F4 and every other item checked with its command, one line per item in the LOG; `grep -c 'TASK:' modules/04-java-collections-internals.md` prints 0; every ledger row of M04 §3 whose primary target is 04 is `written` with its question or section; Standard checks row 8 (full build, `-DexcludedGroups=docker` if Docker is absent) plus rows 4, 5, 6; module-stats row 04 has no flag.
- Done by: S20261122-0001-claudecode-cloud (claude-opus-5-5)

### REVIEW-M04 · L
- Status: `done` · Deps: CLOSE-M04 · needs: none
- Files touched: `_meta/reviews/REVIEW-M04.md`, `_meta/TASKS.md` (FIX tasks), `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: RUN.md §4 (independent review); the module file; [M04](modules/M04.md); STYLE-GUIDE; [QUALITY-BAR](QUALITY-BAR.md).
- Acceptance: run in a session different from every `Done by` of M04's tasks, or by a fresh read-only subagent given only the module path, QUALITY-BAR, STYLE-GUIDE and M04; every finding has a severity, location and fix, and becomes a FIX task or a recorded rejection.
- Done by: S20261122-0001-claudecode-cloud (a fresh read-only general-purpose subagent on sonnet, a model that wrote none of M04; the main session transcribed its verdict into [REVIEW-M04](reviews/REVIEW-M04.md): CHANGES_REQUIRED, 0 BLOCKER · 0 MAJOR · 8 MINOR · 7 NIT → FIX-M04-01..04)

### FIX-M04-01 · S · Factual accuracy and wording
- Status: `done` · Deps: REVIEW-M04 · needs: none · Source: REVIEW-M04 Group A, findings 1–7
- Files touched: `modules/04-java-collections-internals.md`, `_meta/reviews/REVIEW-M04.md` (Resolutions), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: [REVIEW-M04](reviews/REVIEW-M04.md) (the findings named, and its main-session notes), the module file, STYLE-GUIDE. Line numbers are not used: locate each finding by its quoted text.
- Acceptance:
  - Findings 1–7 are fixed, each checked against src.zip or the Javadoc first: the `SequencedCollection` and `Deque` supertypes, the `List.of(E)` overload choice, `Deque.getFirst` `@since`, and the `null` key rules.
  - A finding that the source contradicts is rejected in Resolutions, and its text is left unchanged.
  - Standard checks rows 5 and 6 pass, and row 6 shows no flag for 04.
- Done by: S20261122-0301-claudecode-cloud (claude-opus-5-5)

### FIX-M04-02 · S · Unconfirmed quotes and plan references
- Status: `done` · Deps: REVIEW-M04 · needs: none · Source: REVIEW-M04 findings 8, 9, 11
- Files touched: `modules/04-java-collections-internals.md`, `SOURCES.md` (only if a URL changes), `_meta/reviews/REVIEW-M04.md`, `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: [REVIEW-M04](reviews/REVIEW-M04.md) (the findings named, and its main-session notes), the module file, STYLE-GUIDE. Line numbers are not used: locate each finding by its quoted text.
- Acceptance:
  - Finding 8: read JEP 180, the Collections Design FAQ, the compatibility page and the two `ArrayDeque` source paths with `curl` (openjdk.org, docs.oracle.com and raw.githubusercontent.com are reachable).
    - Every quote not found verbatim is shortened, paraphrased with its tag, or removed.
    - Every path that does not resolve is replaced by one that does.
    - Each result is logged.
  - Finding 9: the two references to the plan are reworded.
  - Finding 11: markers are added at first mention, or the Version-notes placement is accepted in Resolutions with the reason.
  - Rows 5 and 6 pass.
- Done by: S20261122-0301-claudecode-cloud (claude-opus-5-5)

### FIX-M04-03 · M · Citation density (readability)
- Status: `done` · Deps: FIX-M04-01, FIX-M04-02 · needs: none · Source: REVIEW-M04 finding 13
- Files touched: `modules/04-java-collections-internals.md`, `_meta/reviews/REVIEW-M04.md`, `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: [REVIEW-M04](reviews/REVIEW-M04.md) (the findings named, and its main-session notes), the module file, STYLE-GUIDE. Line numbers are not used: locate each finding by its quoted text.
- Acceptance:
  - Within one paragraph, repeated tags that cite the same file are merged into one tag at the end of the paragraph, or after the last sentence that file covers (STYLE-GUIDE §4.1).
  - These tags stay where they are:
    - tags on different files;
    - `[Lab: …]` tags that name different tests;
    - tags inside callouts and tables.
  - No claim loses its basis.
  - Before/after tag counts are logged.
  - Rows 5 and 6 pass.
- Done by: S20261122-0301-claudecode-cloud (claude-opus-5-5)

### FIX-M04-04 · S · Nits: §4 security item, Excerpt indentation, `put` length, glosses
- Status: `done` · Deps: REVIEW-M04 · needs: none · Source: REVIEW-M04 findings 10, 12, 14, 15
- Files touched: `modules/04-java-collections-internals.md`, `labs/java-language/src/main/java/dev/interview/javalanguage/m04/ex2/SimpleHashMap.java` (finding 14), `_meta/reviews/REVIEW-M04.md`, `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: [REVIEW-M04](reviews/REVIEW-M04.md) (the findings named, and its main-session notes), the module file, STYLE-GUIDE. Line numbers are not used: locate each finding by its quoted text.
- Acceptance:
  - Finding 10: the three dedented Excerpts (Q04_02, Q04_07) are made verbatim, so that `grep -F` finds every line.
  - Finding 12: one `**Security:**` item in §4.
  - Finding 14: `put` is at or under 20 lines, and the Ex04.2 Complete snippet stays byte-identical to the file.
  - Finding 15: one-line glosses for "amortized constant" and the Poisson table.
  - Rows 4 and 3 pass for `java-language` (SimpleHashMapTest 6/6); rows 5 and 6 pass.
- Done by: S20261122-0301-claudecode-cloud (claude-opus-5-5)

### PLAN-M05 · M
- Status: `done` · Deps: G1 (ticked), REVIEW-M04 fixes done · needs: none
- Files touched: `_meta/modules/M05.md`, `modules/05-java-lambdas-streams-optional.md` (skeleton with `<!-- TASK: <ID> -->` regions, STYLE-GUIDE §2.4), `labs/java-language/**` (package `dev.interview.javalanguage.m05`: one smoke test), `_meta/TASKS.md` (append SEC, QB, EX, CLOSE, REVIEW tasks), `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: RUN.md §9; SYLLABUS §1 row 05, §4 module 05 checklist (and its delegated boundaries); STYLE-GUIDE; [QUALITY-BAR](QUALITY-BAR.md); ledger rows targeting 05; `labs/java-language/`; the `### Q` headings of modules 01, 02, 03, 04 and 17; [M04](modules/M04.md) as the shape reference.
- Acceptance: the RUN.md §9 outputs 1 to 4; breadth gate (every SYLLABUS 05 checkbox and every ledger row targeting 05 has a section, a question or a recorded reason); the skeleton has every heading and anchor; Standard checks rows 3 (no Docker needed), 4, 5, 6 pass for `java-language`; SEC, QB, EX, CLOSE tasks appended with inputs, files, `needs:` and acceptance.
- Done by: S20261122-0601-claudecode-cloud (claude-opus-5-5, main session; smoke test written and run in the main session, no java-workflow skill in this harness)

Appended by PLAN-M05 (S20261122-0601-claudecode-cloud). Plan: [M05](modules/M05.md). Shared rules for every task below: write only inside the task's own `<!-- TASK: <ID> -->` region(s) of `modules/05-java-lambdas-streams-optional.md`, in one edit at the end; lab paths are under `labs/java-language/src/{main,test}/java/dev/interview/javalanguage/m05/` (main and test mirror each other); `m01.support.OutputCapture` and `m01.support.InMemoryCompiler` are read-only; R2 tests assert diagnostic keys, never message text; R3 (compiled form) per M05 §1, never asserting a synthetic method name beyond the `lambda$` prefix; parallel-stream tests assert invariants or permitted sets only (no thread-to-element mapping, split counts or elapsed time); `SOURCES.md` under a "05 java-lambdas-streams-optional" heading for every new URL; `VERSIONS.md` only to add a Java feature-status row the task verified (SEC-M05-07: stream gatherers); `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md` for bookkeeping. No task needs Docker or vision. Java 25 final features only. No dependency is added. No length target (SYLLABUS §9 decision 21). Every task that writes Java follows the java-workflow skill where the harness has it; otherwise tests first in the main session.

### SEC-M05-01 · M · §1 Functional interfaces and lambda expressions
- Status: `done` · Deps: none · needs: none
- Files touched: `modules/05-java-lambdas-streams-optional.md` (region `SEC-M05-01`), lab `m05/s01/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M05](modules/M05.md) §1 (lab design), §2 (boundaries) and §4 entry §1; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §1 (M05 §3); src.zip for JDK sources; openjdk.org (with `curl`) for JEPs.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M05 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M05 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261122-0601-claudecode-cloud (claude-opus-5-5; main session, tests first, no java-workflow skill in this harness)

### SEC-M05-02 · M · §2 How lambdas compile and capture: `invokedynamic` and effectively final
- Status: `done` · Deps: SEC-M05-01 · needs: none
- Files touched: `modules/05-java-lambdas-streams-optional.md` (region `SEC-M05-02`), lab `m05/s02/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules; `m05/support/**` if an R3 helper is built (M05 §7)
- Inputs: [M05](modules/M05.md) §1 (lab design), §2 (boundaries) and §4 entry §2; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §2 (M05 §3); src.zip for JDK sources; openjdk.org (with `curl`) for JEPs.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M05 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M05 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261122-0902-claudecode-cloud (claude-opus-5-5; main session, tests first, no java-workflow skill in this harness)

### SEC-M05-03 · M · §3 Method references
- Status: `done` · Deps: SEC-M05-02 · needs: none
- Files touched: `modules/05-java-lambdas-streams-optional.md` (region `SEC-M05-03`), lab `m05/s03/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M05](modules/M05.md) §1 (lab design), §2 (boundaries) and §4 entry §3; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §3 (M05 §3); src.zip for JDK sources; openjdk.org (with `curl`) for JEPs.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M05 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M05 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261122-0902-claudecode-cloud (claude-opus-5-5; main session, tests first, no java-workflow skill in this harness)

### SEC-M05-04 · M · §4 Stream pipelines: laziness, short-circuiting and encounter order
- Status: `done` · Deps: SEC-M05-03 · needs: none
- Files touched: `modules/05-java-lambdas-streams-optional.md` (region `SEC-M05-04`), lab `m05/s04/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M05](modules/M05.md) §1 (lab design), §2 (boundaries) and §4 entry §4; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §4 (M05 §3); src.zip for JDK sources; openjdk.org (with `curl`) for JEPs.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M05 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M05 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261122-1201-claudecode-cloud (claude-opus-5-5; main session, tests first, no java-workflow skill in this harness)

### SEC-M05-05 · M · §5 Collectors: `toMap`, `groupingBy`, `teeing` and writing your own
- Status: `done` · Deps: SEC-M05-04 · needs: none
- Files touched: `modules/05-java-lambdas-streams-optional.md` (region `SEC-M05-05`), lab `m05/s05/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M05](modules/M05.md) §1 (lab design), §2 (boundaries) and §4 entry §5; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §5 (M05 §3); src.zip for JDK sources; openjdk.org (with `curl`) for JEPs.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M05 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M05 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261122-1201-claudecode-cloud (claude-opus-5-5; main session, tests first, no java-workflow skill in this harness)

### SEC-M05-06 · M · §6 Primitive streams, `flatMap`, `mapMulti` and `reduce` vs `collect`
- Status: `done` · Deps: SEC-M05-05 · needs: none
- Files touched: `modules/05-java-lambdas-streams-optional.md` (region `SEC-M05-06`), lab `m05/s06/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M05](modules/M05.md) §1 (lab design), §2 (boundaries) and §4 entry §6; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §6 (M05 §3); src.zip for JDK sources; openjdk.org (with `curl`) for JEPs.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M05 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M05 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261122-1502-claudecode-cloud (claude-opus-5-5; main session, tests first, no java-workflow skill in this harness)

### SEC-M05-07 · M · §7 Stream gatherers
- Status: `done` · Deps: SEC-M05-06 · needs: none
- Files touched: `modules/05-java-lambdas-streams-optional.md` (region `SEC-M05-07`), lab `m05/s07/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M05](modules/M05.md) §1 (lab design), §2 (boundaries) and §4 entry §7; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §7 (M05 §3); src.zip for JDK sources; openjdk.org (with `curl`) for JEPs.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M05 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M05 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261122-1502-claudecode-cloud (claude-opus-5-5; main session, tests first, no java-workflow skill in this harness)

### SEC-M05-08 · M · §8 Parallel streams and the common `ForkJoinPool`
- Status: `done` · Deps: SEC-M05-07 · needs: none
- Files touched: `modules/05-java-lambdas-streams-optional.md` (region `SEC-M05-08`), lab `m05/s08/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M05](modules/M05.md) §1 (lab design), §2 (boundaries) and §4 entry §8; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §8 (M05 §3); src.zip for JDK sources; openjdk.org (with `curl`) for JEPs.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M05 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M05 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261122-1801-claudecode-cloud (claude-opus-5-5)

### SEC-M05-09 · M · §9 Checked exceptions and resources in lambdas and streams
- Status: `done` · Deps: SEC-M05-08 · needs: none
- Files touched: `modules/05-java-lambdas-streams-optional.md` (region `SEC-M05-09`), lab `m05/s09/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M05](modules/M05.md) §1 (lab design), §2 (boundaries) and §4 entry §9; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §9 (M05 §3); src.zip for JDK sources; openjdk.org (with `curl`) for JEPs.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M05 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M05 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261123-0001-claudecode-cloud (claude-opus-5-5; main session, tests first, no java-workflow skill in this harness)

### SEC-M05-10 · M · §10 `Optional`: a return type for maybe-absent results
- Status: `done` · Deps: SEC-M05-09 · needs: none
- Files touched: `modules/05-java-lambdas-streams-optional.md` (region `SEC-M05-10`), lab `m05/s10/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M05](modules/M05.md) §1 (lab design), §2 (boundaries) and §4 entry §10; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); the ledger rows homed in §10 (M05 §3); src.zip for JDK sources; openjdk.org (with `curl`) for JEPs.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M05 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M05 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261123-0001-claudecode-cloud (claude-opus-5-5; main session, tests first, no java-workflow skill in this harness)

### QB-M05-01 · M · Q05.01–Q05.08
- Status: `done` · Deps: SEC-M05-01, -02, -03 · needs: none
- Files touched: `modules/05-java-lambdas-streams-optional.md` (region `QB-M05-01`), lab `m05/outputs/**` (main `Q05_mm` classes and their tests), `SOURCES.md`
- Inputs: [M05](modules/M05.md) §5 rows Q05.01–Q05.08 and §3; STYLE-GUIDE §5, §7.3–7.5; [QUALITY-BAR](QUALITY-BAR.md) C, D; the sections each question drills.
- Acceptance: each question keeps the skeleton's anchor and heading, has a `<!-- ledger: … -->` line where M05 §5 lists rows (and fixes the source errors M05 §3 lists), and all five answer parts (QUALITY-BAR D1); every `Output` answer asserted by a test whose `@DisplayName` starts with its ID (nondeterministic outputs as a permitted set); Production scenario answers follow D9 and do not repeat a section callout; each answer answers its question and links its section for the mechanism (no re-teaching, REVIEW-M03 G1); follow-ups answered; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261123-0602-claudecode-cloud (claude-opus-5-5)

### QB-M05-02 · M · Q05.09–Q05.16
- Status: `done` · Deps: SEC-M05-04, -05 · needs: none
- Files touched: `modules/05-java-lambdas-streams-optional.md` (region `QB-M05-02`), lab `m05/outputs/**` (main `Q05_mm` classes and their tests), `SOURCES.md`
- Inputs: [M05](modules/M05.md) §5 rows Q05.09–Q05.16 and §3; STYLE-GUIDE §5, §7.3–7.5; [QUALITY-BAR](QUALITY-BAR.md) C, D; the sections each question drills.
- Acceptance: each question keeps the skeleton's anchor and heading, has a `<!-- ledger: … -->` line where M05 §5 lists rows (and fixes the source errors M05 §3 lists), and all five answer parts (QUALITY-BAR D1); every `Output` answer asserted by a test whose `@DisplayName` starts with its ID (nondeterministic outputs as a permitted set); Production scenario answers follow D9 and do not repeat a section callout; each answer answers its question and links its section for the mechanism (no re-teaching, REVIEW-M03 G1); follow-ups answered; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261123-0602-claudecode-cloud (claude-opus-5-5)

### QB-M05-03 · M · Q05.17–Q05.24
- Status: `done` · Deps: SEC-M05-06, -07, -08 · needs: none
- Files touched: `modules/05-java-lambdas-streams-optional.md` (region `QB-M05-03`), lab `m05/outputs/**` (main `Q05_mm` classes and their tests), `SOURCES.md`
- Inputs: [M05](modules/M05.md) §5 rows Q05.17–Q05.24 and §3; STYLE-GUIDE §5, §7.3–7.5; [QUALITY-BAR](QUALITY-BAR.md) C, D; the sections each question drills.
- Acceptance: each question keeps the skeleton's anchor and heading, has a `<!-- ledger: … -->` line where M05 §5 lists rows (and fixes the source errors M05 §3 lists), and all five answer parts (QUALITY-BAR D1); every `Output` answer asserted by a test whose `@DisplayName` starts with its ID (nondeterministic outputs as a permitted set); Production scenario answers follow D9 and do not repeat a section callout; each answer answers its question and links its section for the mechanism (no re-teaching, REVIEW-M03 G1); follow-ups answered; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261123-1201-claudecode-cloud (claude-opus-5-5, main session)

### QB-M05-04 · M · Q05.25–Q05.30
- Status: `done` · Deps: SEC-M05-08, -09, -10 · needs: none
- Files touched: `modules/05-java-lambdas-streams-optional.md` (region `QB-M05-04`), lab `m05/outputs/**` (main `Q05_mm` classes and their tests), `SOURCES.md`
- Inputs: [M05](modules/M05.md) §5 rows Q05.25–Q05.30 and §3; STYLE-GUIDE §5, §7.3–7.5; [QUALITY-BAR](QUALITY-BAR.md) C, D; the sections each question drills.
- Acceptance: each question keeps the skeleton's anchor and heading, has a `<!-- ledger: … -->` line where M05 §5 lists rows (and fixes the source errors M05 §3 lists), and all five answer parts (QUALITY-BAR D1); every `Output` answer asserted by a test whose `@DisplayName` starts with its ID (nondeterministic outputs as a permitted set); Production scenario answers follow D9 and do not repeat a section callout; each answer answers its question and links its section for the mechanism (no re-teaching, REVIEW-M03 G1); follow-ups answered; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261123-1201-claudecode-cloud (claude-opus-5-5, main session)

### EX-M05-01 · M · Ex05.1 · An order report with collectors
- Status: `done` · Deps: SEC-M05-04, -05, -06 · needs: none
- Files touched: `modules/05-java-lambdas-streams-optional.md` (region `EX-M05-01`), lab `m05/ex1/**` (main: starting code if any, and the solution; test: one test per criterion), `SOURCES.md`
- Inputs: [M05](modules/M05.md) §6 row Ex05.1; STYLE-GUIDE §7.1, §8.1; [QUALITY-BAR](QUALITY-BAR.md) E; the sections it uses.
- Acceptance: QUALITY-BAR E1 anatomy; every M05 §6 criterion has a test `@DisplayName("Ex05.1 · …")` and every such test maps to a criterion (E2); the solution follows STYLE-GUIDE §7.1 (E4); Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261123-1801-claudecode-cloud (claude-opus-5-5)

### EX-M05-02 · M · Ex05.2 · A custom `Collector` that is correct in parallel
- Status: `done` · Deps: SEC-M05-05, -08 · needs: none
- Files touched: `modules/05-java-lambdas-streams-optional.md` (region `EX-M05-02`), lab `m05/ex2/**` (main: starting code if any, and the solution; test: one test per criterion), `SOURCES.md`
- Inputs: [M05](modules/M05.md) §6 row Ex05.2; STYLE-GUIDE §7.1, §8.1; [QUALITY-BAR](QUALITY-BAR.md) E; the sections it uses.
- Acceptance: QUALITY-BAR E1 anatomy; every M05 §6 criterion has a test `@DisplayName("Ex05.2 · …")` and every such test maps to a criterion (E2); the solution follows STYLE-GUIDE §7.1 (E4); Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261123-1801-claudecode-cloud (claude-opus-5-5)

### EX-M05-03 · M · Ex05.3 · A gatherer: deduplicate consecutive elements and batch them
- Status: `done` · Deps: SEC-M05-04, -07 · needs: none
- Files touched: `modules/05-java-lambdas-streams-optional.md` (region `EX-M05-03`), lab `m05/ex3/**` (main: starting code if any, and the solution; test: one test per criterion), `SOURCES.md`
- Inputs: [M05](modules/M05.md) §6 row Ex05.3; STYLE-GUIDE §7.1, §8.1; [QUALITY-BAR](QUALITY-BAR.md) E; the sections it uses.
- Acceptance: QUALITY-BAR E1 anatomy; every M05 §6 criterion has a test `@DisplayName("Ex05.3 · …")` and every such test maps to a criterion (E2); the solution follows STYLE-GUIDE §7.1 (E4); Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261124-0001-claudecode-cloud (claude-opus-5-5)

### EX-M05-04 · M · Ex05.4 · A config loader: checked exceptions, results and `Optional`
- Status: `done` · Deps: SEC-M05-09, -10 · needs: none
- Files touched: `modules/05-java-lambdas-streams-optional.md` (region `EX-M05-04`), lab `m05/ex4/**` (main: starting code if any, and the solution; test: one test per criterion), `SOURCES.md`
- Inputs: [M05](modules/M05.md) §6 row Ex05.4; STYLE-GUIDE §7.1, §8.1; [QUALITY-BAR](QUALITY-BAR.md) E; the sections it uses.
- Acceptance: QUALITY-BAR E1 anatomy; every M05 §6 criterion has a test `@DisplayName("Ex05.4 · …")` and every such test maps to a criterion (E2); the solution follows STYLE-GUIDE §7.1 (E4); Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261124-0001-claudecode-cloud (claude-opus-5-5)

### CLOSE-M05 · M
- Status: `done` · Deps: every SEC, QB and EX task of M05 · needs: none
- Files touched: `modules/05-java-lambdas-streams-optional.md` (the three `CLOSE-M05` regions: Summary, Check your understanding, Connections), `PROGRESS.md` (row 05), `_meta/sources/*.md` (status `written` for every primary row of M05 §3), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: the whole module; [M05](modules/M05.md) §2, §3; STYLE-GUIDE §2.3, §9; [QUALITY-BAR](QUALITY-BAR.md) (all items).
- Acceptance: QUALITY-BAR F1–F4 and every other item checked with its command, one line per item in the LOG; `grep -c 'TASK:' modules/05-java-lambdas-streams-optional.md` prints 0; every ledger row of M05 §3 whose primary target is 05 is `written` with its question or section; Standard checks row 8 (full build, `-DexcludedGroups=docker` if Docker is absent) plus rows 4, 5, 6; module-stats row 05 has no flag.
- Done by: S20261124-0001-claudecode-cloud (claude-opus-5-5)

### REVIEW-M05 · L
- Status: `done` · Deps: CLOSE-M05 · needs: none
- Files touched: `_meta/reviews/REVIEW-M05.md`, `_meta/TASKS.md` (FIX tasks), `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: RUN.md §4 (independent review); the module file; [M05](modules/M05.md); STYLE-GUIDE; [QUALITY-BAR](QUALITY-BAR.md).
- Acceptance: run in a session different from every `Done by` of M05's tasks, or by a fresh read-only subagent given only the module path, QUALITY-BAR, STYLE-GUIDE and M05; every finding has a severity, location and fix, and becomes a FIX task or a recorded rejection.
- Done by: S20261124-0001-claudecode-cloud (a fresh read-only general-purpose subagent on sonnet, a model that wrote none of M05; the main session transcribed its verdict into [REVIEW-M05](reviews/REVIEW-M05.md): CHANGES_REQUIRED, 0 BLOCKER · 1 MAJOR · 7 MINOR · 7 NIT → FIX-M05-01..04)

### FIX-M05-01 · M · Factual accuracy (findings 1, 3, 4, 5, 10)
- Status: `done` · Deps: REVIEW-M05 · needs: none
- Files touched: `modules/05-java-lambdas-streams-optional.md` (§1 lambda vs anonymous class bullet and Version notes, §2 How it works and Version notes, Q05.17, Ex05.2 follow-up, §9 quote), possibly `labs/java-language/src/test/java/dev/interview/javalanguage/m05/s02/CompiledFormTest.java` (finding 5), `SOURCES.md`, `_meta/reviews/REVIEW-M05.md` (Resolutions), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: [REVIEW-M05](reviews/REVIEW-M05.md) (the findings named); the module locations quoted there; STYLE-GUIDE §4; [QUALITY-BAR](QUALITY-BAR.md).
- Acceptance: each finding verified in its source first (JDK 18 release note, JLS 25 §17.4.3/§17.4.5, `Stream.collect` Javadoc, `Stream` class Javadoc), then applied or recorded as rejected with evidence in REVIEW-M05 "Resolutions"; Standard checks rows 3 (if a test changed), 4, 5, 6.
- Done by: S20261124-0601-claudecode-cloud (claude-opus-5-5, main session)

### FIX-M05-02 · S · Sources, tags and status markers (findings 2, 6, 7, 9)
- Status: `done` · Deps: REVIEW-M05 · needs: none
- Files touched: `modules/05-java-lambdas-streams-optional.md`, `SOURCES.md` (05 block), possibly `labs/java-language/src/test/java/dev/interview/javalanguage/m05/s03/MethodReferenceRulesTest.java` (9: the ambiguity clause), `_meta/reviews/REVIEW-M05.md`, `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: [REVIEW-M05](reviews/REVIEW-M05.md) (the findings named); the module locations quoted there; STYLE-GUIDE §4; [QUALITY-BAR](QUALITY-BAR.md).
- Acceptance: the jcmd URL in the 05 block; status markers at first body mention (STYLE-GUIDE §4.2); each listed paragraph carries a tag that supports it; unsupported clauses dropped or tagged; Standard checks rows 3 (if a test changed), 4, 5, 6.
- Done by: S20261124-0601-claudecode-cloud (claude-opus-5-5, main session)

### FIX-M05-03 · M · Terms, answer order and repetition (findings 8, 11, 12)
- Status: `done` · Deps: REVIEW-M05 · needs: none
- Files touched: `modules/05-java-lambdas-streams-optional.md`, `_meta/reviews/REVIEW-M05.md`, `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: [REVIEW-M05](reviews/REVIEW-M05.md) (the findings named); the module locations quoted there; STYLE-GUIDE §4; [QUALITY-BAR](QUALITY-BAR.md).
- Acceptance: every term in finding 8 glossed or linked at first use; Q05.27 and Q05.30 follow D1 order; the repetitions in finding 12 replaced by links, every remaining claim keeping its tag; rows 5, 6.
- Done by: S20261124-0601-claudecode-cloud (claude-opus-5-5, main session)

### FIX-M05-04 · S · Exercise wording and §7 security item (findings 13, 14, 15)
- Status: `done` · Deps: REVIEW-M05 · needs: none
- Files touched: `modules/05-java-lambdas-streams-optional.md` (Ex05.1 Constraints, Ex05.4 criterion (4), §7 Best practices), `_meta/reviews/REVIEW-M05.md`, `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: [REVIEW-M05](reviews/REVIEW-M05.md) (the findings named); the module locations quoted there; STYLE-GUIDE §4; [QUALITY-BAR](QUALITY-BAR.md).
- Acceptance: the wording fixes applied (E2 mapping unchanged); one §7 `**Security:**` item; rows 5, 6.
- Done by: S20261124-0601-claudecode-cloud (claude-opus-5-5, main session)

### PLAN-M06 · M
- Status: `done` · Deps: G1 (ticked), REVIEW-M05 fixes done · needs: none
- Files touched: `_meta/modules/M06.md`, `modules/06-java-exceptions-strings-io.md` (skeleton with `<!-- TASK: <ID> -->` regions, STYLE-GUIDE §2.4), `labs/java-language/**` (package `dev.interview.javalanguage.m06`: one smoke test), `_meta/TASKS.md` (append SEC, QB, EX, CLOSE, REVIEW tasks), `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: RUN.md §9; SYLLABUS §1 row 06, §4 module 06 checklist (and its delegated boundaries); STYLE-GUIDE; [QUALITY-BAR](QUALITY-BAR.md); ledger rows targeting 06; `labs/java-language/`; the `### Q` headings of modules 01, 02, 03, 04, 05 and 17; [M05](modules/M05.md) as the shape reference.
- Acceptance: the RUN.md §9 outputs 1 to 4; breadth gate (every SYLLABUS 06 checkbox and every ledger row targeting 06 has a section, a question or a recorded reason); the skeleton has every heading and anchor; Standard checks rows 3 (no Docker needed), 4, 5, 6 pass for `java-language`; SEC, QB, EX, CLOSE tasks appended with inputs, files, `needs:` and acceptance.
- Done by: S20261124-0601-claudecode-cloud (claude-opus-5-5, main session)

Appended by PLAN-M06 (S20261124-0601-claudecode-cloud). Plan: [M06](modules/M06.md). Shared rules for every task below: write only inside the task's own `<!-- TASK: <ID> -->` region(s) of `modules/06-java-exceptions-strings-io.md`, in one edit at the end; lab paths are under `labs/java-language/src/{main,test}/java/dev/interview/javalanguage/m06/` (main and test mirror each other); `m01.support.OutputCapture`, `m01.support.InMemoryCompiler` and `m05.support.ClassFileView` are read-only; R2 tests assert diagnostic keys, never message text; tests that touch JVM-wide state (default uncaught handler, default locale) restore it, and no test sets the JVM-wide serial filter (M06 §1); executor and handler tests wait on latches or futures, never on `sleep`, and assert no timing; `SOURCES.md` under a "06 java-exceptions-strings-io" heading for every new URL; `VERSIONS.md` only to add a Java feature-status row the task verified; `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md` for bookkeeping. No task needs Docker or vision. Java 25 final features only. No dependency is added. No length target (SYLLABUS §9 decision 21). Every task that writes Java follows the java-workflow skill where the harness has it; otherwise tests first in the main session.

### SEC-M06-01 · M · §1 The exception hierarchy: `Throwable`, `Error`, checked and unchecked
- Status: `done` · Deps: none · needs: none
- Files touched: `modules/06-java-exceptions-strings-io.md` (region `SEC-M06-01`), lab `m06/s01/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M06](modules/M06.md) §1 (lab design), §2 (boundaries), §3 (ledger rows homed in §1) and §4 entry §1; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); src.zip for JDK sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JLS and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M06 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M06 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261124-1201-claudecode-cloud (claude-opus-5-5, main session)

### SEC-M06-02 · M · §2 `try`, `catch` and `finally`: control flow and compile-time rules
- Status: `done` · Deps: SEC-M06-01 · needs: none
- Files touched: `modules/06-java-exceptions-strings-io.md` (region `SEC-M06-02`), lab `m06/s02/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules; `m06/support/**` if a child-JVM helper is built (M06 §7)
- Inputs: [M06](modules/M06.md) §1 (lab design), §2 (boundaries), §3 (ledger rows homed in §2) and §4 entry §2; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); src.zip for JDK sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JLS and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M06 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M06 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261124-1201-claudecode-cloud (claude-opus-5-5, main session)

### SEC-M06-03 · M · §3 try-with-resources, suppressed exceptions and chaining
- Status: `done` · Deps: SEC-M06-02 · needs: none
- Files touched: `modules/06-java-exceptions-strings-io.md` (region `SEC-M06-03`), lab `m06/s03/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M06](modules/M06.md) §1 (lab design), §2 (boundaries), §3 (ledger rows homed in §3) and §4 entry §3; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); src.zip for JDK sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JLS and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M06 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M06 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261124-1802-claudecode-cloud (claude-opus-5-5)

### SEC-M06-04 · M · §4 Custom exceptions, the cost of stack traces, and the JVM's errors
- Status: `done` · Deps: SEC-M06-03 · needs: none
- Files touched: `modules/06-java-exceptions-strings-io.md` (region `SEC-M06-04`), lab `m06/s04/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M06](modules/M06.md) §1 (lab design), §2 (boundaries), §3 (ledger rows homed in §4) and §4 entry §4; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); src.zip for JDK sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JLS and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M06 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M06 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261124-1802-claudecode-cloud (claude-opus-5-5)

### SEC-M06-05 · M · §5 Exceptions at boundaries and uncaught exceptions
- Status: `done` · Deps: SEC-M06-04 · needs: none
- Files touched: `modules/06-java-exceptions-strings-io.md` (region `SEC-M06-05`), lab `m06/s05/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M06](modules/M06.md) §1 (lab design), §2 (boundaries), §3 (ledger rows homed in §5) and §4 entry §5; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); src.zip for JDK sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JLS and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M06 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M06 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261125-0002-claudecode-cloud (claude-opus-5-5)

### SEC-M06-06 · M · §6 Strings: the pool, compact strings, concatenation and the `String` API
- Status: `done` · Deps: SEC-M06-05 · needs: none
- Files touched: `modules/06-java-exceptions-strings-io.md` (region `SEC-M06-06`), lab `m06/s06/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M06](modules/M06.md) §1 (lab design), §2 (boundaries), §3 (ledger rows homed in §6) and §4 entry §6; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); src.zip for JDK sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JLS and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M06 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M06 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261125-0002-claudecode-cloud (claude-opus-5-5)

### SEC-M06-07 · M · §7 Unicode and charsets: `char`, code points and encodings
- Status: `done` · Deps: SEC-M06-06 · needs: none
- Files touched: `modules/06-java-exceptions-strings-io.md` (region `SEC-M06-07`), lab `m06/s07/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules; `m06/support/ChildJvm.java` (an overload that passes JVM options and environment variables to the child JVM, added before the task started, S20261125-0602)
- Inputs: [M06](modules/M06.md) §1 (lab design), §2 (boundaries), §3 (ledger rows homed in §7) and §4 entry §7; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); src.zip for JDK sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JLS and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M06 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M06 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261125-0602-claudecode-cloud (claude-opus-5-5)

### SEC-M06-08 · M · §8 I/O: byte and character streams, buffering and NIO.2
- Status: `done` · Deps: SEC-M06-07 · needs: none
- Files touched: `modules/06-java-exceptions-strings-io.md` (region `SEC-M06-08`), lab `m06/s08/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M06](modules/M06.md) §1 (lab design), §2 (boundaries), §3 (ledger rows homed in §8) and §4 entry §8; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); src.zip for JDK sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JLS and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M06 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M06 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261125-0602-claudecode-cloud (claude-opus-5-5)

### SEC-M06-09 · M · §9 Java serialization and its risks
- Status: `done` · Deps: SEC-M06-08 · needs: none
- Files touched: `modules/06-java-exceptions-strings-io.md` (region `SEC-M06-09`), lab `m06/s09/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M06](modules/M06.md) §1 (lab design), §2 (boundaries), §3 (ledger rows homed in §9) and §4 entry §9; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); src.zip for JDK sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JLS and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M06 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M06 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261125-1201-claudecode-cloud (claude-opus-5-5)

### SEC-M06-10 · M · §10 Internationalization: `Locale`, `ResourceBundle` and locale-sensitive formatting
- Status: `done` · Deps: SEC-M06-09 · needs: none
- Files touched: `modules/06-java-exceptions-strings-io.md` (region `SEC-M06-10`), lab `m06/s10/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules; `labs/java-language/src/test/resources/m06/**` (resource bundles)
- Inputs: [M06](modules/M06.md) §1 (lab design), §2 (boundaries), §3 (ledger rows homed in §10) and §4 entry §10; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); src.zip for JDK sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JLS and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M06 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M06 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261125-1201-claudecode-cloud (claude-opus-5-5)

### QB-M06-01 · M · Q06.01–Q06.07
- Status: `done` · Deps: SEC-M06-01, -02, -03 · needs: none
- Files touched: `modules/06-java-exceptions-strings-io.md` (region `QB-M06-01`), lab `m06/outputs/**` (main `Q06_mm` classes and their tests), `SOURCES.md`
- Inputs: [M06](modules/M06.md) §5 rows Q06.01–Q06.07 and §3; STYLE-GUIDE §5, §7.3–7.5; [QUALITY-BAR](QUALITY-BAR.md) C, D; the sections each question drills.
- Acceptance: each question keeps the skeleton's anchor and heading, has a `<!-- ledger: … -->` line where M06 §5 lists rows (primary and duplicate IDs, and fixes the source errors in those rows' Notes), and all five answer parts (QUALITY-BAR D1); every `Output` answer asserted by a test whose `@DisplayName` starts with its ID; Production scenario answers follow D9 and do not repeat a section callout; each answer answers its question and links its section for the mechanism (no re-teaching, REVIEW-M03 G1); follow-ups answered; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261125-1801-claudecode-cloud (claude-opus-5-5)

### QB-M06-02 · M · Q06.08–Q06.14
- Status: `done` · Deps: SEC-M06-03, -04, -05 · needs: none
- Files touched: `modules/06-java-exceptions-strings-io.md` (region `QB-M06-02`), lab `m06/outputs/**` (main `Q06_mm` classes and their tests), `SOURCES.md`
- Inputs: [M06](modules/M06.md) §5 rows Q06.08–Q06.14 and §3; STYLE-GUIDE §5, §7.3–7.5; [QUALITY-BAR](QUALITY-BAR.md) C, D; the sections each question drills.
- Acceptance: each question keeps the skeleton's anchor and heading, has a `<!-- ledger: … -->` line where M06 §5 lists rows (primary and duplicate IDs, and fixes the source errors in those rows' Notes), and all five answer parts (QUALITY-BAR D1); every `Output` answer asserted by a test whose `@DisplayName` starts with its ID; Production scenario answers follow D9 and do not repeat a section callout; each answer answers its question and links its section for the mechanism (no re-teaching, REVIEW-M03 G1); follow-ups answered; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261126-0001-claudecode-cloud (claude-opus-5-5)

### QB-M06-03 · M · Q06.15–Q06.21
- Status: `done` · Deps: SEC-M06-06, -07 · needs: none
- Files touched: `modules/06-java-exceptions-strings-io.md` (region `QB-M06-03`), lab `m06/outputs/**` (main `Q06_mm` classes and their tests), `SOURCES.md`
- Inputs: [M06](modules/M06.md) §5 rows Q06.15–Q06.21 and §3; STYLE-GUIDE §5, §7.3–7.5; [QUALITY-BAR](QUALITY-BAR.md) C, D; the sections each question drills.
- Acceptance: each question keeps the skeleton's anchor and heading, has a `<!-- ledger: … -->` line where M06 §5 lists rows (primary and duplicate IDs, and fixes the source errors in those rows' Notes), and all five answer parts (QUALITY-BAR D1); every `Output` answer asserted by a test whose `@DisplayName` starts with its ID; Production scenario answers follow D9 and do not repeat a section callout; each answer answers its question and links its section for the mechanism (no re-teaching, REVIEW-M03 G1); follow-ups answered; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261126-0601-claudecode-cloud (claude-opus-5-5)

### QB-M06-04 · M · Q06.22–Q06.26
- Status: `done` · Deps: SEC-M06-07, -08, -09, -10 · needs: none
- Files touched: `modules/06-java-exceptions-strings-io.md` (region `QB-M06-04`), lab `m06/outputs/**` (main `Q06_mm` classes and their tests), `SOURCES.md`
- Inputs: [M06](modules/M06.md) §5 rows Q06.22–Q06.26 and §3; STYLE-GUIDE §5, §7.3–7.5; [QUALITY-BAR](QUALITY-BAR.md) C, D; the sections each question drills.
- Acceptance: each question keeps the skeleton's anchor and heading, has a `<!-- ledger: … -->` line where M06 §5 lists rows (primary and duplicate IDs, and fixes the source errors in those rows' Notes), and all five answer parts (QUALITY-BAR D1); every `Output` answer asserted by a test whose `@DisplayName` starts with its ID; Production scenario answers follow D9 and do not repeat a section callout; each answer answers its question and links its section for the mechanism (no re-teaching, REVIEW-M03 G1); follow-ups answered; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261126-1201-claudecode-cloud (model identifier not recorded: cloud harness policy)

### EX-M06-01 · M · Ex06.1 · A batch exporter that never loses an error
- Status: `done` · Deps: SEC-M06-02, -03, -04, -08 · needs: none
- Files touched: `modules/06-java-exceptions-strings-io.md` (region `EX-M06-01`), lab `m06/ex1/**` (main: starting code if any, and the solution; test: one test per criterion), `SOURCES.md`
- Inputs: [M06](modules/M06.md) §6 row Ex06.1; STYLE-GUIDE §7.1, §8.1; [QUALITY-BAR](QUALITY-BAR.md) E; the sections it uses.
- Acceptance: QUALITY-BAR E1 anatomy; every M06 §6 criterion has a test `@DisplayName("Ex06.1 · …")` and every such test maps to a criterion (E2); the solution follows STYLE-GUIDE §7.1 (E4); Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261126-1801-claudecode-cloud (main session; model omitted in pushed files per the cloud harness rule)

### EX-M06-02 · M · Ex06.2 · A Unicode-safe text toolkit
- Status: `done` · Deps: SEC-M06-06, -07 · needs: none
- Files touched: `modules/06-java-exceptions-strings-io.md` (region `EX-M06-02`), lab `m06/ex2/**` (main: starting code if any, and the solution; test: one test per criterion), `SOURCES.md`
- Inputs: [M06](modules/M06.md) §6 row Ex06.2; STYLE-GUIDE §7.1, §8.1; [QUALITY-BAR](QUALITY-BAR.md) E; the sections it uses.
- Acceptance: QUALITY-BAR E1 anatomy; every M06 §6 criterion has a test `@DisplayName("Ex06.2 · …")` and every such test maps to a criterion (E2); the solution follows STYLE-GUIDE §7.1 (E4); Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261127-0001-claudecode-cloud (main session; model omitted in pushed files per the cloud harness rule)

### EX-M06-03 · M · Ex06.3 · Safe deserialization of a legacy cache entry
- Status: `done` · Deps: SEC-M06-04, -09 · needs: none
- Files touched: `modules/06-java-exceptions-strings-io.md` (region `EX-M06-03`), lab `m06/ex3/**` (main: starting code if any, and the solution; test: one test per criterion), `SOURCES.md`
- Inputs: [M06](modules/M06.md) §6 row Ex06.3; STYLE-GUIDE §7.1, §8.1; [QUALITY-BAR](QUALITY-BAR.md) E; the sections it uses.
- Acceptance: QUALITY-BAR E1 anatomy; every M06 §6 criterion has a test `@DisplayName("Ex06.3 · …")` and every such test maps to a criterion (E2); the solution follows STYLE-GUIDE §7.1 (E4); Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261127-0601-claudecode-cloud (main session; model omitted in pushed files per the cloud harness rule)

### CLOSE-M06 · M
- Status: `done` · Deps: every SEC, QB and EX task of M06 · needs: none
- Files touched: `modules/06-java-exceptions-strings-io.md` (the three `CLOSE-M06` regions: Summary, Check your understanding, Connections), `PROGRESS.md` (row 06), `_meta/sources/*.md` (status `written` for every primary row of M06 §3), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: the whole module; [M06](modules/M06.md) §2, §3; STYLE-GUIDE §2.3, §9; [QUALITY-BAR](QUALITY-BAR.md) (all items).
- Acceptance: QUALITY-BAR F1–F4 and every other item checked with its command, one line per item in the LOG; `grep -c 'TASK:' modules/06-java-exceptions-strings-io.md` prints 0; every ledger row of M06 §3 whose primary target is 06 is `written` with its question or section (the two `architect-md` secondary rows untouched); Standard checks row 8 (full build, `-DexcludedGroups=docker` if Docker is absent) plus rows 4, 5, 6; module-stats row 06 has no flag.
- Done by: S20261127-1201-claudecode-cloud (main session; model omitted in pushed files per the cloud harness rule). QUALITY-BAR B10 failed (1 body callout, core needs ≥ 2) → FIX-M06-01.

### FIX-M06-01 · M · QUALITY-BAR B10: a second `Production scenario` callout in the body
- Status: `done` · Deps: CLOSE-M06 · needs: none · found by CLOSE-M06 (S20261127-1201-claudecode-cloud)
- Finding: `grep -c '\*\*Production scenario:' modules/06-java-exceptions-strings-io.md` → 1 (§3 only); QUALITY-BAR B10 and STYLE-GUIDE §6 require at least 2 in a core module. The plan (M06 §4) placed none in §5, §7 (their incidents are Q06.13 and Q06.22, which a callout must not repeat), §6 or §9.
- Files touched: `modules/06-java-exceptions-strings-io.md` (one new callout inside the chosen section's "Failure modes and operations", inserted in one edit), possibly one new test class under `labs/java-language/src/test/java/dev/interview/javalanguage/m06/s0N/` if a claim needs a lab, `SOURCES.md` (new URLs), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: STYLE-GUIDE §6 (callout format: framing as the interviewer says it, then diagnosis evidence, fix, prevention); the chosen section in full; Q06.12, Q06.13, Q06.22, Q06.25 (so the callout does not repeat them). Candidates, best first: §4, a deploy after which every request fails with `NoClassDefFoundError: Could not initialize class …` while the JAR is present, and the real `ExceptionInInitializerError` is one earlier log line (evidence: the first occurrence in the log, the JDK 18+ cause; fix: make the initializer not throw, or initialize lazily and fail per call; prevention: a start-up readiness check that touches the class); §8, `Too many open files` from streams that are never closed (evidence: `/proc/<pid>/fd` count, `lsof`; fix: try-with-resources; prevention: a file-descriptor gauge); §9, a rolling deploy whose old and new instances share a cache and fail with `InvalidClassException` (link Ex06.3's follow-up rather than repeat it).
- Acceptance: `grep -c '\*\*Production scenario:'` → 2; the callout follows STYLE-GUIDE §6 and every claim has a basis tag (lab test, JDK 25 source or Javadoc); no repetition of a Production scenario question; Standard checks rows 3 and 4 if a test is added, rows 5 and 6.
- Done by: S20261127-1801-claudecode-cloud (main session; model omitted in pushed files per the cloud harness rule). Callout in §4 (Failure modes and operations), the `Could not initialize class` deploy incident; new lab class `StartupInitializationCheckTest` (2 tests).

### REVIEW-M06 · L
- Status: `done` · Deps: CLOSE-M06 · needs: none
- Files touched: `_meta/reviews/REVIEW-M06.md`, `_meta/TASKS.md` (FIX tasks), `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: RUN.md §4 (independent review); the module file; [M06](modules/M06.md); STYLE-GUIDE; [QUALITY-BAR](QUALITY-BAR.md).
- Acceptance: run in a session different from every `Done by` of M06's tasks, or by a fresh read-only subagent given only the module path, QUALITY-BAR, STYLE-GUIDE and M06; every finding has a severity, location and fix, and becomes a FIX task or a recorded rejection.
- Done by: S20261127-1801-claudecode-cloud (a fresh read-only general-purpose subagent on sonnet, a model that wrote none of M06; the main session transcribed its verdict into [REVIEW-M06](reviews/REVIEW-M06.md): CHANGES_REQUIRED, 0 BLOCKER · 2 MAJOR · 8 MINOR · 6 NIT → FIX-M06-02..05; finding 15 rejected)

### FIX-M06-02 · M · Factual accuracy (findings 1, 2, 3, 4, 5, 11, 16)
- Status: `done` · Deps: REVIEW-M06 · needs: none
- Files touched: `modules/06-java-exceptions-strings-io.md` (Q06.01 Short answer; §7 line ~865, §7 Best practices, Q06.20 Short answer; Q06.06 prompt and Full explanation; §1 Version notes; Q06.16; §1 "Choosing checked or unchecked"; Q06.25 bullet), possibly a test in `labs/java-language/src/test/java/dev/interview/javalanguage/m06/s07/` (BMP emoji `length()`), `SOURCES.md` (finding 5's row, if unused elsewhere), `_meta/reviews/REVIEW-M06.md` (Resolutions), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: [REVIEW-M06](reviews/REVIEW-M06.md) (the findings named); the module locations quoted there; STYLE-GUIDE; [QUALITY-BAR](QUALITY-BAR.md).
- Acceptance: each finding verified in its source first (JLS 25 §14.20 and §11.1.1, `javac` on the snippet, JDK 15 release notes, HotSpot jdk-25-ga `globals.hpp`, a lab assertion for U+2764/U+2705 `length()` 1), then applied or recorded as rejected with evidence in Resolutions; Standard checks rows 3 and 4 (if a test changed), 5, 6.
- Done by: S20261128-0001-claudecode-cloud (main session)

### FIX-M06-03 · S · SOURCES.md 06 block (finding 6)
- Status: `done` · Deps: REVIEW-M06 · needs: none
- Files touched: `SOURCES.md` (06 block), `_meta/reviews/REVIEW-M06.md` (Resolutions), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: [REVIEW-M06](reviews/REVIEW-M06.md) (the findings named); the module locations quoted there; STYLE-GUIDE; [QUALITY-BAR](QUALITY-BAR.md).
- Acceptance: a script lists every URL in the module and finds each under the `06` heading of SOURCES.md (0 missing); row 5.
- Done by: S20261128-0001-claudecode-cloud (main session)

### FIX-M06-04 · M · Teaching and format (findings 7, 8, 9)
- Status: `done` · Deps: REVIEW-M06 · needs: none
- Files touched: `modules/06-java-exceptions-strings-io.md` (first uses of JIT/C2, CLDR, JFR, BMP, NFC/NFD, shutdown hooks; approach and steps before the snippets of Q06.09, Q06.14, Q06.22, Q06.23, Q06.25, Q06.26 and §1 `UncheckedThrow`; prompts for Q06.23–Q06.26), `_meta/reviews/REVIEW-M06.md` (Resolutions), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: [REVIEW-M06](reviews/REVIEW-M06.md) (the findings named); the module locations quoted there; STYLE-GUIDE; [QUALITY-BAR](QUALITY-BAR.md).
- Acceptance: each term glossed (and linked to its owning module) at first use; each named snippet preceded by an approach and 2–4 numbered steps; each of Q06.23–Q06.26 has a prompt before `<details>`; any new claim tagged; rows 5, 6.
- Done by: S20261128-0001-claudecode-cloud (main session)

### FIX-M06-05 · S · Rendering and nits (findings 10, 12, 13, 14)
- Status: `done` · Deps: REVIEW-M06 · needs: none
- Files touched: `modules/06-java-exceptions-strings-io.md` (raw U+FFFF/U+FEFF at lines ~863, 877, 909; `File.toURL` marker; Ex06.3 criterion (4) sentence; Ex06.1 criterion (2) wording), `_meta/reviews/REVIEW-M06.md` (Resolutions), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: [REVIEW-M06](reviews/REVIEW-M06.md) (the findings named); the module locations quoted there; STYLE-GUIDE; [QUALITY-BAR](QUALITY-BAR.md).
- Acceptance: `grep -P '\x{FFFF}|\x{FEFF}'` on the module → 0; `File.toURL`'s `@Deprecated` checked in JDK 25 `src.zip` before writing the marker; rows 5, 6.
- Done by: S20261128-0001-claudecode-cloud (main session)

### PLAN-M07 · M
- Status: `done` · Deps: G1 (ticked), REVIEW-M06 fixes done · needs: none
- Files touched: `_meta/modules/M07.md`, `modules/07-java-modern-language-features.md` (skeleton with `<!-- TASK: <ID> -->` regions, STYLE-GUIDE §2.4), `labs/java-language/**` (package `dev.interview.javalanguage.m07`: one smoke test), `_meta/TASKS.md` (append SEC, QB, EX, CLOSE, REVIEW tasks), `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: RUN.md §9; SYLLABUS §1 row 07, §4 module 07 checklist (and its delegated boundaries); STYLE-GUIDE; [QUALITY-BAR](QUALITY-BAR.md); ledger rows targeting 07; `labs/java-language/`; the `### Q` headings of modules 01 to 06 and 17; [M06](modules/M06.md) as the shape reference.
- Acceptance: the RUN.md §9 outputs 1 to 4; breadth gate (every SYLLABUS 07 checkbox and every ledger row targeting 07 has a section, a question or a recorded reason); the skeleton has every heading and anchor; Standard checks rows 3 (no Docker needed), 4, 5, 6 pass for `java-language`; SEC, QB, EX, CLOSE tasks appended with inputs, files, `needs:` and acceptance.
- Done by: S20261128-0001-claudecode-cloud (main session)

Appended by PLAN-M07 (S20261128-0001-claudecode-cloud). Plan: [M07](modules/M07.md). Shared rules for every task below: write only inside the task's own `<!-- TASK: <ID> -->` region(s) of `modules/07-java-modern-language-features.md`, in one edit at the end; lab paths are under `labs/java-language/src/{main,test}/java/dev/interview/javalanguage/m07/` (main and test mirror each other); `m01.support.OutputCapture`, `m01.support.InMemoryCompiler`, `m05.support.ClassFileView` and `m06.support.ChildJvm` are read-only, and `m07.support.*` is read-only to every task except the one that creates each helper (SEC-M07-02: the separate-compilation helper, if built; SEC-M07-07: `ModuleWorkspace`); R2 tests assert diagnostic keys, never message text; preview code (JEP 507) is compiled only in memory with `--release 25 --enable-preview` and never appears in `src/main`; `java.time` tests use a fixed `Clock` or explicit `ZoneId`, and any test that sets `TimeZone.setDefault` restores it; `HttpClient` tests use a loopback `HttpServer` on port 0 and assert outcomes, never timing; module tests build their own `ModuleLayer` under a `@TempDir` and never touch the boot layer; `SOURCES.md` under a "07 java-modern-language-features" heading for every new URL; `VERSIONS.md` only to add a Java feature-status row the task verified (SEC-M07-01 adds the "Java language JEPs" table); `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md` for bookkeeping. No task needs Docker or vision. No dependency is added. No length target (SYLLABUS §9 decision 21). Every task that writes Java follows the java-workflow skill where the harness has it; otherwise tests first in the main session.

### SEC-M07-01 · M · §1 The release model: cadence, LTS and preview features
- Status: `done` · Deps: none · needs: none
- Files touched: `modules/07-java-modern-language-features.md` (region `SEC-M07-01`), lab `m07/s01/**` (main and test), `SOURCES.md`; `VERSIONS.md` (new "Java language JEPs" table: the M07 header's JEPs, each read from its JEP page in this task)
- Inputs: [M07](modules/M07.md) §1 (lab design), §2 (boundaries), §3 (ledger rows homed in §1) and §4 entry §1; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); src.zip for JDK sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JLS, the JVMS, the man pages and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M07 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M07 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`. VERSIONS.md gains the "Java language JEPs" table with a Source line and the date checked.
- Done by: S20261128-0602-claudecode-cloud (main session; tests first, one red run from a test-setup source-name mistake, not a claim)

### SEC-M07-02 · M · §2 `var` and `switch` expressions
- Status: `done` · Deps: SEC-M07-01 · needs: none
- Files touched: `modules/07-java-modern-language-features.md` (region `SEC-M07-02`), lab `m07/s02/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules; `labs/java-language/src/test/java/dev/interview/javalanguage/m07/support/**` (the separate-compilation helper, only if this task builds it)
- Inputs: [M07](modules/M07.md) §1 (lab design), §2 (boundaries), §3 (ledger rows homed in §2) and §4 entry §2; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); src.zip for JDK sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JLS, the JVMS, the man pages and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M07 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M07 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261128-1202-claudecode-cloud (main session; tests first, red run on the missing main classes)

### SEC-M07-03 · M · §3 Sealed classes and interfaces
- Status: `done` · Deps: SEC-M07-02 · needs: none
- Files touched: `modules/07-java-modern-language-features.md` (region `SEC-M07-03`), lab `m07/s03/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M07](modules/M07.md) §1 (lab design), §2 (boundaries), §3 (ledger rows homed in §3) and §4 entry §3; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); src.zip for JDK sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JLS, the JVMS, the man pages and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M07 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M07 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261128-1801-claudecode-cloud (main session; tests first, red run on the missing main classes)

### SEC-M07-04 · M · §4 Pattern matching: `instanceof`, record patterns and unnamed patterns
- Status: `done` · Deps: SEC-M07-03 · needs: none
- Files touched: `modules/07-java-modern-language-features.md` (region `SEC-M07-04`), lab `m07/s04/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M07](modules/M07.md) §1 (lab design), §2 (boundaries), §3 (ledger rows homed in §4) and §4 entry §4; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); src.zip for JDK sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JLS, the JVMS, the man pages and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M07 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M07 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261128-2216-claudecode-cloud (main session; tests first, red run on the missing main classes)

### SEC-M07-05 · M · §5 Pattern matching for `switch`: guards, dominance, `null` and exhaustiveness
- Status: `done` · Deps: SEC-M07-04 · needs: none
- Files touched: `modules/07-java-modern-language-features.md` (region `SEC-M07-05`), lab `m07/s05/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M07](modules/M07.md) §1 (lab design), §2 (boundaries), §3 (ledger rows homed in §5) and §4 entry §5; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); src.zip for JDK sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JLS, the JVMS, the man pages and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M07 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M07 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261129-0001-claudecode-cloud (main session; tests first, red run on the missing main classes)

### SEC-M07-06 · M · §6 Java 25 language additions: module import declarations (retitled by HOUSE-11, SYLLABUS §9 decision 22)
- Status: `done` · Deps: SEC-M07-05 · needs: none
- Files touched: `modules/07-java-modern-language-features.md` (region `SEC-M07-06`), lab `m07/s06/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M07](modules/M07.md) §1 (lab design), §2 (boundaries), §3 (ledger rows homed in §6) and §4 entry §6; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); src.zip for JDK sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JLS, the JVMS, the man pages and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M07 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M07 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261129-0601-claudecode-cloud (main session; no subagents)

### SEC-M07-07 · M · §7 The module system (JPMS)
- Status: `done` · Deps: SEC-M07-06 · needs: none
- Files touched: `modules/07-java-modern-language-features.md` (region `SEC-M07-07`), lab `m07/s07/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules; `labs/java-language/src/test/java/dev/interview/javalanguage/m07/support/ModuleWorkspace.java` (created here, read-only afterwards)
- Inputs: [M07](modules/M07.md) §1 (lab design), §2 (boundaries), §3 (ledger rows homed in §7) and §4 entry §7; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); src.zip for JDK sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JLS, the JVMS, the man pages and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M07 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M07 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`. `ModuleWorkspace` has its own test (`M07 support · …`) and no method over 20 lines.
- Done by: S20261129-1202-claudecode-cloud (main session; no subagents; `ModuleWorkspace` and its test written first, then the section tests, red runs logged)

### SEC-M07-08 · M · §8 `HttpClient` and the library changes worth knowing
- Status: `done` · Deps: SEC-M07-07 · needs: none
- Files touched: `modules/07-java-modern-language-features.md` (region `SEC-M07-08`), lab `m07/s08/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M07](modules/M07.md) §1 (lab design), §2 (boundaries), §3 (ledger rows homed in §8) and §4 entry §8; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); src.zip for JDK sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JLS, the JVMS, the man pages and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M07 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M07 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261129-1801-claudecode-cloud (main session; no subagents; tests first, red run on the missing main classes)

### SEC-M07-09 · M · §9 Date and time: from `Date` and `Calendar` to `java.time`
- Status: `done` · Deps: SEC-M07-08 · needs: none
- Files touched: `modules/07-java-modern-language-features.md` (region `SEC-M07-09`), lab `m07/s09/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M07](modules/M07.md) §1 (lab design), §2 (boundaries), §3 (ledger rows homed in §9) and §4 entry §9; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); src.zip for JDK sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JLS, the JVMS, the man pages and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M07 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M07 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261130-0002-claudecode-cloud (main session)

### SEC-M07-10 · M · §10 Migration paths from Java 8 to 25
- Status: `done` · Deps: SEC-M07-09 · needs: none
- Files touched: `modules/07-java-modern-language-features.md` (region `SEC-M07-10`), lab `m07/s10/**` (main and test), `SOURCES.md`; `VERSIONS.md` only per the shared rules
- Inputs: [M07](modules/M07.md) §1 (lab design), §2 (boundaries), §3 (ledger rows homed in §10) and §4 entry §10; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); src.zip for JDK sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JLS, the JVMS, the man pages and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M07 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify in the task" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M07 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261130-0601-claudecode-cloud (main session)

### QB-M07-01 · M · Q07.01–Q07.07
- Status: `done` · Deps: SEC-M07-01, -02, -03 · needs: none
- Files touched: `modules/07-java-modern-language-features.md` (region `QB-M07-01`), lab `m07/outputs/**` (main `Q07_mm` classes and their tests), `SOURCES.md`
- Inputs: [M07](modules/M07.md) §5 rows Q07.01–Q07.07 and §3; STYLE-GUIDE §5, §7.3–7.5; [QUALITY-BAR](QUALITY-BAR.md) C, D; the sections each question drills.
- Acceptance: each question keeps the skeleton's anchor and heading, has a `<!-- ledger: … -->` line where M07 §5 lists rows (primary, secondary and duplicate IDs, and fixes the source errors in those rows' Notes), a prompt between the heading and `<details>`, and all five answer parts (QUALITY-BAR D1); every `Output` answer asserted by a test whose `@DisplayName` starts with its ID; Production scenario answers follow D9 and do not repeat a section callout; each answer answers its question and links its section for the mechanism (no re-teaching, REVIEW-M03 G1); every non-trivial snippet preceded by its approach and numbered steps (STYLE-GUIDE §2.2(4)); terms glossed or linked at first use; follow-ups answered; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261130-1202-claudecode-cloud (main session)

### QB-M07-02 · M · Q07.08–Q07.13
- Status: `done` · Deps: SEC-M07-03, -04, -05 · needs: none
- Files touched: `modules/07-java-modern-language-features.md` (region `QB-M07-02`), lab `m07/outputs/**` (main `Q07_mm` classes and their tests), `SOURCES.md`; `labs/java-language/src/test/java/dev/interview/javalanguage/m07/support/**` read-only (separate compilation for Q07.13)
- Inputs: [M07](modules/M07.md) §5 rows Q07.08–Q07.13 and §3; STYLE-GUIDE §5, §7.3–7.5; [QUALITY-BAR](QUALITY-BAR.md) C, D; the sections each question drills.
- Acceptance: each question keeps the skeleton's anchor and heading, has a `<!-- ledger: … -->` line where M07 §5 lists rows (primary, secondary and duplicate IDs, and fixes the source errors in those rows' Notes), a prompt between the heading and `<details>`, and all five answer parts (QUALITY-BAR D1); every `Output` answer asserted by a test whose `@DisplayName` starts with its ID; Production scenario answers follow D9 and do not repeat a section callout; each answer answers its question and links its section for the mechanism (no re-teaching, REVIEW-M03 G1); every non-trivial snippet preceded by its approach and numbered steps (STYLE-GUIDE §2.2(4)); terms glossed or linked at first use; follow-ups answered; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261130-1801-claudecode-cloud (main session)

### QB-M07-03 · M · Q07.14–Q07.20
- Status: `done` · Deps: SEC-M07-06, -07, -08 · needs: none
- Files touched: `modules/07-java-modern-language-features.md` (region `QB-M07-03`), lab `m07/outputs/**` (main `Q07_mm` classes and their tests), `SOURCES.md`
- Inputs: [M07](modules/M07.md) §5 rows Q07.14–Q07.20 and §3; STYLE-GUIDE §5, §7.3–7.5; [QUALITY-BAR](QUALITY-BAR.md) C, D; the sections each question drills.
- Acceptance: each question keeps the skeleton's anchor and heading, has a `<!-- ledger: … -->` line where M07 §5 lists rows (primary, secondary and duplicate IDs, and fixes the source errors in those rows' Notes), a prompt between the heading and `<details>`, and all five answer parts (QUALITY-BAR D1); every `Output` answer asserted by a test whose `@DisplayName` starts with its ID; Production scenario answers follow D9 and do not repeat a section callout; each answer answers its question and links its section for the mechanism (no re-teaching, REVIEW-M03 G1); every non-trivial snippet preceded by its approach and numbered steps (STYLE-GUIDE §2.2(4)); terms glossed or linked at first use; follow-ups answered; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261201-0002-claudecode-cloud (main session)

### QB-M07-04 · M · Q07.21–Q07.26
- Status: `done` · Deps: SEC-M07-07, -08, -09, -10 · needs: none
- Files touched: `modules/07-java-modern-language-features.md` (region `QB-M07-04`), lab `m07/outputs/**` (main `Q07_mm` classes and their tests), `SOURCES.md`
- Inputs: [M07](modules/M07.md) §5 rows Q07.21–Q07.26 and §3; STYLE-GUIDE §5, §7.3–7.5; [QUALITY-BAR](QUALITY-BAR.md) C, D; the sections each question drills.
- Acceptance: each question keeps the skeleton's anchor and heading, has a `<!-- ledger: … -->` line where M07 §5 lists rows (primary, secondary and duplicate IDs, and fixes the source errors in those rows' Notes), a prompt between the heading and `<details>`, and all five answer parts (QUALITY-BAR D1); every `Output` answer asserted by a test whose `@DisplayName` starts with its ID; Production scenario answers follow D9 and do not repeat a section callout; each answer answers its question and links its section for the mechanism (no re-teaching, REVIEW-M03 G1); every non-trivial snippet preceded by its approach and numbered steps (STYLE-GUIDE §2.2(4)); terms glossed or linked at first use; follow-ups answered; Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261201-0601-claudecode-cloud (main session)

### EX-M07-01 · M · Ex07.1 · Replace a legacy billing calendar with `java.time`
- Status: `done` · Deps: SEC-M07-08, -09 · needs: none
- Files touched: `modules/07-java-modern-language-features.md` (region `EX-M07-01`), lab `m07/ex1/**` (main: starting code if any, and the solution; test: one test per criterion), `SOURCES.md`
- Inputs: [M07](modules/M07.md) §6 row Ex07.1; STYLE-GUIDE §7.1, §8.1; [QUALITY-BAR](QUALITY-BAR.md) E; the sections it uses (§9, §8).
- Acceptance: QUALITY-BAR E1 anatomy; every M07 §6 criterion has a test `@DisplayName("Ex07.1 · …")` and every such test maps to a criterion (E2); the solution follows STYLE-GUIDE §7.1 (E4); Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261201-1201-claudecode-cloud (main session)

### EX-M07-02 · M · Ex07.2 · An expression evaluator with sealed types and pattern `switch`
- Status: `done` · Deps: SEC-M07-02, -03, -04, -05 · needs: none
- Files touched: `modules/07-java-modern-language-features.md` (region `EX-M07-02`), lab `m07/ex2/**` (main: starting code if any, and the solution; test: one test per criterion), `SOURCES.md`
- Inputs: [M07](modules/M07.md) §6 row Ex07.2; STYLE-GUIDE §7.1, §8.1; [QUALITY-BAR](QUALITY-BAR.md) E; the sections it uses (§3, §4, §5, §2).
- Acceptance: QUALITY-BAR E1 anatomy; every M07 §6 criterion has a test `@DisplayName("Ex07.2 · …")` and every such test maps to a criterion (E2); the solution follows STYLE-GUIDE §7.1 (E4); Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261201-1801-claudecode-cloud (main session)

### EX-M07-03 · M · Ex07.3 · A modular plugin host
- Status: `done` · Deps: SEC-M07-06, -07, -10 · needs: none
- Files touched: `modules/07-java-modern-language-features.md` (region `EX-M07-03`), lab `m07/ex3/**` (main: starting code if any, and the solution; test: one test per criterion), `SOURCES.md`
- Inputs: [M07](modules/M07.md) §6 row Ex07.3; STYLE-GUIDE §7.1, §8.1; [QUALITY-BAR](QUALITY-BAR.md) E; the sections it uses (§7, §10, §6).
- Acceptance: QUALITY-BAR E1 anatomy; every M07 §6 criterion has a test `@DisplayName("Ex07.3 · …")` and every such test maps to a criterion (E2); the solution follows STYLE-GUIDE §7.1 (E4); Standard checks rows 3, 4, 5, 6 for `java-language`.
- Done by: S20261202-0002-claudecode-cloud (main session)

### CLOSE-M07 · M
- Status: `done` · Deps: every SEC, QB and EX task of M07 · needs: none
- Files touched: `modules/07-java-modern-language-features.md` (the three `CLOSE-M07` regions: Summary, Check your understanding, Connections), `PROGRESS.md` (row 07), `_meta/sources/*.md` (status `written` for every primary row of M07 §3), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: the whole module; [M07](modules/M07.md) §2, §3; STYLE-GUIDE §2.3, §9; [QUALITY-BAR](QUALITY-BAR.md) (all items).
- Acceptance: QUALITY-BAR F1–F4 and every other item checked with its command, one line per item in the LOG; `grep -c 'TASK:' modules/07-java-modern-language-features.md` prints 0; every ledger row of M07 §3 whose primary target is 07 is `written` with its question or section (secondary rows untouched); Standard checks row 8 (full build, `-DexcludedGroups=docker` if Docker is absent) plus rows 4, 5, 6; module-stats row 07 has no flag.
- Done by: S20261202-0602-claudecode-cloud (main session)

### REVIEW-M07 · L
- Status: `done` · Deps: CLOSE-M07 · needs: none
- Files touched: `_meta/reviews/REVIEW-M07.md`, `_meta/TASKS.md` (FIX tasks), `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: RUN.md §4 (independent review); the module file; [M07](modules/M07.md); STYLE-GUIDE; [QUALITY-BAR](QUALITY-BAR.md).
- Acceptance: run in a session different from every `Done by` of M07's tasks, or by a fresh read-only subagent given only the module path, QUALITY-BAR, STYLE-GUIDE and M07; every finding has a severity, location and fix, and becomes a FIX task or a recorded rejection.
- Done by: S20261202-1202-claudecode-cloud (a fresh read-only general-purpose subagent on sonnet, in a session other than every M07 `Done by`; the main session transcribed its verdict into [REVIEW-M07](reviews/REVIEW-M07.md): CHANGES_REQUIRED, 0 BLOCKER · 0 MAJOR · 9 MINOR · 5 NIT → FIX-M07-01..04; N2 and N5 rejected)

### FIX-M07-01 · S · SOURCES.md 07 block (finding 1)
- Status: `done` · Deps: REVIEW-M07 · needs: none
- Files touched: `SOURCES.md` (07 block), `_meta/reviews/REVIEW-M07.md` (Resolutions), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: [REVIEW-M07](reviews/REVIEW-M07.md) (the findings named); the module locations quoted there; STYLE-GUIDE; [QUALITY-BAR](QUALITY-BAR.md).
- Acceptance: a script lists every URL in the module and finds each under the `07` heading of SOURCES.md (0 missing); row 5.
- Done by: S20261202-1202-claudecode-cloud (main session)

### FIX-M07-02 · M · Snippet kinds and Output tags (findings 2, 3, 4)
- Status: `done` · Deps: REVIEW-M07 · needs: none
- Files touched: `modules/07-java-modern-language-features.md` (Q07.07 Excerpt block; Q07.15 files 1–3 and Q07.16 `module pay.core` fences; headings of Q07.07, Q07.15, Q07.18), `PROGRESS.md` (row 07 only if its type mix is shown), `_meta/reviews/REVIEW-M07.md` (Resolutions), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: [REVIEW-M07](reviews/REVIEW-M07.md) (the findings named); the module locations quoted there; STYLE-GUIDE; [QUALITY-BAR](QUALITY-BAR.md).
- Acceptance: the Q07.07 block is a verbatim, in-order subset of `Q07OutputsTest.java` (checked by script) or two Excerpt blocks each with its own first line; the four unmarked fences carry a snippet kind per STYLE-GUIDE and their lines are in the test file in order; the three headings carry `Output`, and each has its `Q07.xx` test whose assertions equal the stated answer; heading changes keep the anchors (`<a id>` lines unchanged); rows 5, 6 (type mix under the caps).
- Done by: S20261202-1202-claudecode-cloud (main session)

### FIX-M07-03 · M · Teaching completeness (findings 5, 6, 7, 9, 10, 12, 13)
- Status: `done` · Deps: REVIEW-M07 · needs: none
- Files touched: `modules/07-java-modern-language-features.md` (§9 Security line ~1677; misconceptions at lines ~353, 354, 532, 534, 536, 1502, 1873; first uses of CGLIB ~512, `invokedynamic` ~584, dead-letter queue ~870, canary ~1717; markers at ~1695–1697, 1738, 2517, 3448; line ~1764; line ~2509; lines ~866/881/2641), `SOURCES.md` (new URLs only), `_meta/reviews/REVIEW-M07.md` (Resolutions), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: [REVIEW-M07](reviews/REVIEW-M07.md) (the findings named); the module locations quoted there; STYLE-GUIDE; [QUALITY-BAR](QUALITY-BAR.md).
- Acceptance: each named practice has a reason; each named misconception says where the myth comes from; each term glossed and linked to its owning module at first use; each removed/deprecated API carries the STYLE-GUIDE status marker at first mention, its version checked against JDK 25 `src.zip` or the release notes; one wording for the guard-exception behavior; every new claim tagged; rows 5, 6.
- Done by: S20261202-1202-claudecode-cloud (main session)

### FIX-M07-04 · S · §6 primer on module vocabulary (finding 8)
- Status: `done` · Deps: REVIEW-M07 · needs: none
- Files touched: `modules/07-java-modern-language-features.md` (top of §6), `_meta/reviews/REVIEW-M07.md` (Resolutions), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: [REVIEW-M07](reviews/REVIEW-M07.md) (the findings named); the module locations quoted there; STYLE-GUIDE; [QUALITY-BAR](QUALITY-BAR.md).
- Acceptance: before the §6 table, a short primer defines `requires`, `requires transitive`, `exports` and qualified `exports … to` and the unnamed module, with JLS 25 §7.7 tags and a link to §7 for the full treatment; no section is moved and no anchor changes; rows 5, 6.
- Done by: S20261202-1202-claudecode-cloud (main session)

### PLAN-M08 · M
- Status: `done` · Deps: G1 (ticked), REVIEW-M07 fixes done · needs: none
- Files touched: `_meta/modules/M08.md`, `modules/08-jvm-memory-and-class-loading.md` (skeleton with `<!-- TASK: <ID> -->` regions, STYLE-GUIDE §2.4), `labs/pom.xml` (`<module>jvm</module>`), `labs/jvm/**` (new Maven module: `pom.xml`, test helpers in `dev.interview.jvm.support`, one smoke test in `dev.interview.jvm.m08.smoke`), `_meta/TASKS.md` (append SEC, QB, EX, CLOSE, REVIEW tasks), `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: RUN.md §9; SYLLABUS §1 row 08, §4 module 08 checklist (and the 01, 05, 06, 07, 09, 10, 11, 15 checklists for boundaries); STYLE-GUIDE; [QUALITY-BAR](QUALITY-BAR.md); ledger rows targeting 08; NEW-TOPICS row "JNI and the Foreign Function and Memory API"; `labs/java-language/` test helpers; the `### Q` headings of modules 01 to 07 and 17; [M07](modules/M07.md) as the shape reference.
- Acceptance: the RUN.md §9 outputs 1 to 4; breadth gate (every SYLLABUS 08 checkbox and every ledger row targeting 08 has a section, a question or a recorded reason); the skeleton has every heading and anchor; Standard checks rows 3 (no Docker needed), 4, 5, 6 pass for `jvm`; SEC, QB, EX, CLOSE tasks appended with inputs, files, `needs:` and acceptance.
- Done by: S20261202-1802-claudecode-cloud (main session)

Appended by PLAN-M08 (S20261202-1802-claudecode-cloud). Plan: [M08](modules/M08.md). Shared rules for every task below: write only inside the task's own `<!-- TASK: <ID> -->` region(s) of `modules/08-jvm-memory-and-class-loading.md`, in one edit at the end; lab paths are under `labs/jvm/src/{main,test}/java/dev/interview/jvm/m08/` (main and test mirror each other); `dev.interview.jvm.support.{InMemoryCompiler,OutputCapture,ClassFileView,ChildJvm}` are read-only, `support.PrintedFlags` (final HotSpot flag values from a child JVM) is created by SEC-M08-01 and `support.AgentJar` by SEC-M08-02, each read-only afterwards, and an `m08.support` initialization-log helper, if built, is created by SEC-M08-04 and read-only afterwards; child-JVM tests go through `support.ChildJvm` (it strips `JAVA_TOOL_OPTIONS`, `_JAVA_OPTIONS`, `JDK_JAVA_OPTIONS`) and never change the test JVM's flags; JIT-, GC- and stack-depth-dependent claims follow M08 §1 "Nondeterminism" (an invariant with a wide margin kept only if stable over repeated runs, otherwise a dated observation or a Doc claim); a deadlock or crash is provoked only in a child JVM that ends itself; HotSpot-specific statements say "in HotSpot" and keep JVMS requirements apart (M08 header); `SOURCES.md` under a "08 jvm-memory-and-class-loading" heading for every new URL; `VERSIONS.md` only to add a JVM feature-status row the task verified (JEP 519 in SEC-M08-02, JEP 454 and 472 in SEC-M08-08) to its "Java language JEPs" table or a new "JVM JEPs" table beside it; `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md` for bookkeeping. No task needs Docker or vision. No dependency is added. No length target (SYLLABUS §9 decision 21). Every task that writes Java follows the java-workflow skill where the harness has it; otherwise tests first in the main session.

### SEC-M08-01 · M · §1 Runtime data areas: heap, stacks, Metaspace, code cache and native memory
- Status: `done` · Deps: none · needs: none
- Files touched: `modules/08-jvm-memory-and-class-loading.md` (region `SEC-M08-01`), lab `m08/s01/**` (main and test), `support/PrintedFlags.java` (test; created here, read-only afterwards: parses `-XX:+PrintFlagsFinal` from a child JVM), `SOURCES.md`
- Inputs: [M08](modules/M08.md) §1 (lab design), §2 (boundaries), §3 (ledger rows homed in §1) and §4 entry §1; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JVMS, the JLS, the man pages and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M08 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M08 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261202-1802-claudecode-cloud (main session; tests first, one red run: the tiered `ReservedCodeCacheSize` printed 240 MiB + 4 KiB, so the test reads whole MiB)

### SEC-M08-02 · M · §2 Object layout: headers, compressed pointers and compact object headers
- Status: `done` · Deps: none · needs: none
- Files touched: `modules/08-jvm-memory-and-class-loading.md` (region `SEC-M08-02`), lab `m08/s02/**` (main and test), `support/AgentJar.java` (test; created here, read-only afterwards); `SOURCES.md`, `VERSIONS.md` (JEP 519 row)
- Inputs: [M08](modules/M08.md) §1 (lab design), §2 (boundaries), §3 (ledger rows homed in §2) and §4 entry §2; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JVMS, the JLS, the man pages and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M08 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M08 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261203-0002-claudecode-cloud (main session)

### SEC-M08-03 · M · §3 Allocation: TLABs, escape analysis and scalar replacement
- Status: `done` · Deps: SEC-M08-01, -02 · needs: none
- Files touched: `modules/08-jvm-memory-and-class-loading.md` (region `SEC-M08-03`), lab `m08/s03/**` (main and test), `SOURCES.md`
- Inputs: [M08](modules/M08.md) §1 (lab design), §2 (boundaries), §3 (ledger rows homed in §3) and §4 entry §3; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JVMS, the JLS, the man pages and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M08 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M08 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261203-0602-claudecode-cloud (main session)

### SEC-M08-04 · M · §4 Class loading, linking and initialization
- Status: `done` · Deps: SEC-M08-01 · needs: none
- Files touched: `modules/08-jvm-memory-and-class-loading.md` (region `SEC-M08-04`), lab `m08/s04/**` (main and test), the initialization-log helper in `m08/support/**` if built (test; created here); `SOURCES.md`
- Inputs: [M08](modules/M08.md) §1 (lab design), §2 (boundaries), §3 (ledger rows homed in §4) and §4 entry §4; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JVMS, the JLS, the man pages and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M08 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M08 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261203-1202-claudecode-cloud (main session; tests first: two red runs, the waiting thread reported `RUNNABLE` instead of `WAITING`/`BLOCKED` and the nested-class read also loaded `this$0`, so the assertions were corrected to the observed behavior)

### SEC-M08-05 · M · §5 Class loaders: delegation, identity, custom loaders and leaks
- Status: `done` · Deps: SEC-M08-04 · needs: none
- Files touched: `modules/08-jvm-memory-and-class-loading.md` (region `SEC-M08-05`), lab `m08/s05/**` (main and test), `SOURCES.md`
- Inputs: [M08](modules/M08.md) §1 (lab design), §2 (boundaries), §3 (ledger rows homed in §5) and §4 entry §5; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JVMS, the JLS, the man pages and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M08 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M08 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261203-1801-claudecode-cloud (main session; tests first: red runs fixed a packaged-source key in the test helpers and a child-JVM pipe overflow from `-Xlog:class+load`, now logged to a file)

### SEC-M08-06 · M · §6 Bytecode basics: `javap`, the constant pool and the invoke instructions
- Status: `done` · Deps: SEC-M08-01 · needs: none
- Files touched: `modules/08-jvm-memory-and-class-loading.md` (region `SEC-M08-06`), lab `m08/s06/**` (main and test), `SOURCES.md`
- Inputs: [M08](modules/M08.md) §1 (lab design), §2 (boundaries), §3 (ledger rows homed in §6) and §4 entry §6; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JVMS, the JLS, the man pages and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M08 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M08 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261204-0001-claudecode-cloud (main session; tests first: red runs corrected the interface-evolution setup (one loader for `Plugin`, `Legacy` and `Host`), the `BootstrapMethodError` message (`bootstrap method initialization exception`, from `BootstrapMethodInvoker`) and the rethrown copy, which has no cause)

### SEC-M08-07 · M · §7 Reflection, `MethodHandle`s and their cost
- Status: `done` · Deps: SEC-M08-04, -06 · needs: none
- Files touched: `modules/08-jvm-memory-and-class-loading.md` (region `SEC-M08-07`), lab `m08/s07/**` (main and test), `SOURCES.md`
- Inputs: [M08](modules/M08.md) §1 (lab design), §2 (boundaries), §3 (ledger rows homed in §7) and §4 entry §7; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JVMS, the JLS, the man pages and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M08 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M08 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261204-0601-claudecode-cloud (main session; tests first: the red run corrected one expectation, an expression lambda around `invokeExact` on a `void` handle, whose call-site return type is `Object` per JLS §15.12.3, which became a Misconception)

### SEC-M08-08 · M · §8 Native code and memory: JNI and the Foreign Function & Memory API
- Status: `done` · Deps: SEC-M08-01 · needs: none
- Files touched: `modules/08-jvm-memory-and-class-loading.md` (region `SEC-M08-08`), lab `m08/s08/**` (main and test), `labs/jvm/pom.xml` (only a surefire `argLine` with `--enable-native-access=ALL-UNNAMED`, if the task chooses it, M08 §1); `SOURCES.md`, `VERSIONS.md` (JEP 454, JEP 472 rows)
- Inputs: [M08](modules/M08.md) §1 (lab design), §2 (boundaries), §3 (ledger rows homed in §8) and §4 entry §8; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JVMS, the JLS, the man pages and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M08 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M08 §2 linked, not re-taught; every named test exists and passes; links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261204-1201-claudecode-cloud (main session; lab written before the prose, first run 23/23 green, so no red run; argLine chosen over asserting the warning in every test, M08 §1 "Native access")

### QB-M08-01 · M · Q08.01–Q08.07
- Status: `done` · Deps: SEC-M08-01, -02 · needs: none
- Files touched: `modules/08-jvm-memory-and-class-loading.md` (region `QB-M08-01`), lab `m08/outputs/**` (main `Q08_mm` classes and their tests), `SOURCES.md`
- Inputs: [M08](modules/M08.md) §5 rows Q08.01–Q08.07; `support.AgentJar` for Q08.06 and §3; STYLE-GUIDE §5, §7.3–7.5; [QUALITY-BAR](QUALITY-BAR.md) C, D; the sections each question drills.
- Acceptance: each question keeps the skeleton's anchor and heading, has a `<!-- ledger: … -->` line where M08 §5 lists rows (primary, secondary and duplicate IDs, and fixes the source errors in those rows' Notes), a prompt between the heading and `<details>`, and all five answer parts (QUALITY-BAR D1); every `Output` answer asserted by a test whose `@DisplayName` starts with its ID; Production scenario answers follow D9 and do not repeat a section callout; each answer answers its question and links its section for the mechanism (no re-teaching); every non-trivial snippet preceded by its approach and numbered steps; terms glossed or linked at first use; follow-ups answered; Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261204-1801-claudecode-cloud (main session; lab first: `Q08_06` with its own `premain` and a manifest-only agent jar written by the test, plus child-JVM checks for Q08.04 (NMT categories), Q08.05 (`UseBiasedLocking` rejected) and Q08.07 (compressed-oops mode per heap size); first run 4/4 green, 3 of 3 runs green)

### QB-M08-02 · M · Q08.08–Q08.13
- Status: `done` · Deps: SEC-M08-03, -04 · needs: none
- Files touched: `modules/08-jvm-memory-and-class-loading.md` (region `QB-M08-02`), lab `m08/outputs/**` (main `Q08_mm` classes and their tests), `SOURCES.md`
- Inputs: [M08](modules/M08.md) §5 rows Q08.08–Q08.13 and §3; STYLE-GUIDE §5, §7.3–7.5; [QUALITY-BAR](QUALITY-BAR.md) C, D; the sections each question drills.
- Acceptance: each question keeps the skeleton's anchor and heading, has a `<!-- ledger: … -->` line where M08 §5 lists rows (primary, secondary and duplicate IDs, and fixes the source errors in those rows' Notes), a prompt between the heading and `<details>`, and all five answer parts (QUALITY-BAR D1); every `Output` answer asserted by a test whose `@DisplayName` starts with its ID; Production scenario answers follow D9 and do not repeat a section callout; each answer answers its question and links its section for the mechanism (no re-teaching); every non-trivial snippet preceded by its approach and numbered steps; terms glossed or linked at first use; follow-ups answered; Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261205-0001-claudecode-cloud (main session; lab written with the prose: `Q08_09`, `Q08_11`, `Q08_12`, `Q08_13` plus 9 new `Q08OutputsTest` tests, first run green, so no red run; Q08.09 and Q08.12 child-JVM tests 3 of 3 runs green, Q08.13 deadlock reproduction 3 of 3)

### QB-M08-03 · M · Q08.14–Q08.19
- Status: `done` · Deps: SEC-M08-05 · needs: none
- Files touched: `modules/08-jvm-memory-and-class-loading.md` (region `QB-M08-03`), lab `m08/outputs/**` (main `Q08_mm` classes and their tests), `SOURCES.md`
- Inputs: [M08](modules/M08.md) §5 rows Q08.14–Q08.19 and §3; STYLE-GUIDE §5, §7.3–7.5; [QUALITY-BAR](QUALITY-BAR.md) C, D; the sections each question drills.
- Acceptance: each question keeps the skeleton's anchor and heading, has a `<!-- ledger: … -->` line where M08 §5 lists rows (primary, secondary and duplicate IDs, and fixes the source errors in those rows' Notes), a prompt between the heading and `<details>`, and all five answer parts (QUALITY-BAR D1); every `Output` answer asserted by a test whose `@DisplayName` starts with its ID; Production scenario answers follow D9 and do not repeat a section callout; each answer answers its question and links its section for the mechanism (no re-teaching); every non-trivial snippet preceded by its approach and numbered steps; terms glossed or linked at first use; follow-ups answered; Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261205-0601-claudecode-cloud (main session; lab written before the prose: `Q08_15` (class-path probe), `Q08_16`, `Q08_18` (Metaspace leak probe), `Q08_19` plus 9 new `Q08OutputsTest` tests; one red run, a test-helper misuse (in-memory source keys given with `.java`, so nothing compiled), no behavior surprise; then 3 of 3 runs green)

### QB-M08-04 · M · Q08.20–Q08.26
- Status: `done` · Deps: SEC-M08-06, -07, -08 · needs: none
- Files touched: `modules/08-jvm-memory-and-class-loading.md` (region `QB-M08-04`), lab `m08/outputs/**` (main `Q08_mm` classes and their tests), `SOURCES.md`
- Inputs: [M08](modules/M08.md) §5 rows Q08.20–Q08.26 and §3; STYLE-GUIDE §5, §7.3–7.5; [QUALITY-BAR](QUALITY-BAR.md) C, D; the sections each question drills.
- Acceptance: each question keeps the skeleton's anchor and heading, has a `<!-- ledger: … -->` line where M08 §5 lists rows (primary, secondary and duplicate IDs, and fixes the source errors in those rows' Notes), a prompt between the heading and `<details>`, and all five answer parts (QUALITY-BAR D1); every `Output` answer asserted by a test whose `@DisplayName` starts with its ID; Production scenario answers follow D9 and do not repeat a section callout; each answer answers its question and links its section for the mechanism (no re-teaching); every non-trivial snippet preceded by its approach and numbered steps; terms glossed or linked at first use; follow-ups answered; Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261205-1201-claudecode-cloud (main session; lab written before the prose: `Q08_20`, `Q08_21`, `Q08_24`, `Q08_26` plus 9 new `Q08OutputsTest` tests, first run green, so no red run; 3 of 3 runs green, including the allocation-per-row comparison)

### EX-M08-01 · M · Ex08.1 · A plugin host with isolated, unloadable plugin loaders
- Status: `done` · Deps: SEC-M08-04, -05 · needs: none
- Files touched: `modules/08-jvm-memory-and-class-loading.md` (region `EX-M08-01`), lab `m08/ex1/**` (main: starting code if any, and the solution; test: one test per criterion), `SOURCES.md`
- Inputs: [M08](modules/M08.md) §6 row Ex08.1; STYLE-GUIDE §7.1, §8.1; [QUALITY-BAR](QUALITY-BAR.md) E; the sections it uses (§5, §4).
- Acceptance: QUALITY-BAR E1 anatomy; every M08 §6 criterion has a test `@DisplayName("Ex08.1 · …")` and every such test maps to a criterion (E2); the solution follows STYLE-GUIDE §7.1 (E4); Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261205-1801-claudecode-cloud (main session; tests written first and red at compile time (`PluginHost`, `PluginClassLoader` missing), then the solution; 30/30 green on the first run; the three GC-collection checks passed in 4 of 4 runs)

### EX-M08-02 · M · Ex08.2 · Shrink a hot cache entry
- Status: `done` · Deps: SEC-M08-02, -03 · needs: none
- Files touched: `modules/08-jvm-memory-and-class-loading.md` (region `EX-M08-02`), lab `m08/ex2/**` (main: starting code if any, and the solution; test: one test per criterion), `SOURCES.md`
- Inputs: [M08](modules/M08.md) §6 row Ex08.2; STYLE-GUIDE §7.1, §8.1; [QUALITY-BAR](QUALITY-BAR.md) E; the sections it uses (§2, §3).
- Acceptance: QUALITY-BAR E1 anatomy; every M08 §6 criterion has a test `@DisplayName("Ex08.2 · …")` and every such test maps to a criterion (E2); the solution follows STYLE-GUIDE §7.1 (E4); Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261206-0001-claudecode-cloud (main session; lab written first and probed in child JVMs before the tests fixed any number (sizes 256/80 default, 200/64 compact; accessor loop 0 vs 72 bytes, stored entry 80), so no red run; 11 tests green on the first run, `CacheEntrySizeTest` 4 of 4 runs green)

### EX-M08-03 · M · Ex08.3 · A property copier: reflection, then method handles
- Status: `done` · Deps: SEC-M08-04, -05, -06, -07 · needs: none
- Files touched: `modules/08-jvm-memory-and-class-loading.md` (region `EX-M08-03`), lab `m08/ex3/**` (main: starting code if any, and the solution; test: one test per criterion), `SOURCES.md`
- Inputs: [M08](modules/M08.md) §6 row Ex08.3; STYLE-GUIDE §7.1, §8.1; [QUALITY-BAR](QUALITY-BAR.md) E; the sections it uses (§7, §6, §4, §5).
- Acceptance: QUALITY-BAR E1 anatomy; every M08 §6 criterion has a test `@DisplayName("Ex08.3 · …")` and every such test maps to a criterion (E2); the solution follows STYLE-GUIDE §7.1 (E4); Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261206-0601-claudecode-cloud (main session)

### CLOSE-M08 · M
- Status: `done` · Deps: every SEC, QB and EX task of M08 · needs: none
- Files touched: `modules/08-jvm-memory-and-class-loading.md` (the three `CLOSE-M08` regions: Summary, Check your understanding, Connections), `PROGRESS.md` (row 08), `_meta/sources/*.md` (status `written` for every primary row of M08 §3), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: the whole module; [M08](modules/M08.md) §2, §3; STYLE-GUIDE §2.3, §9; [QUALITY-BAR](QUALITY-BAR.md) (all items).
- Acceptance: QUALITY-BAR F1–F4 and every other item checked with its command, one line per item in the LOG; `grep -c 'TASK:' modules/08-jvm-memory-and-class-loading.md` prints 0; every ledger row of M08 §3 whose primary target is 08 is `written` with its question or section (secondary rows untouched); the incoming links of 01 §11 and 05 §2 that point at 08 for "a strong path" and "the path to GC roots" land on §1's GC-root paragraph or are reported as a FIX for those modules (M08 §2); Standard checks row 8 (full build, `-DexcludedGroups=docker` if Docker is absent) plus rows 4, 5, 6; module-stats row 08 has no flag.
- Done by: S20261206-1201-claudecode-cloud (main session)

### HOUSE-14 · S · Incoming links to 08 and the SOURCES.md 08 block (found by CLOSE-M08)
- Status: `done` · Deps: CLOSE-M08 · needs: none
- Files touched: `modules/01-java-oop-fundamentals.md` (§11, the "strong path" sentence), `modules/05-java-lambdas-streams-optional.md` (§2, "Captured `this` keeps the owner alive"), `modules/04-java-collections-internals.md` (§4 best practice on `WeakHashMap`; §10 "Memory, stated as structure"), `SOURCES.md` (08 block), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: [M08](modules/M08.md) §2 (the boundary note on GC roots); 08 §1 paragraph "How long things live, and the roots" and §2; the four sentences named below.
- Findings: (1) 01 §11 "An object stays alive while a strong path reaches it ([08])" (link to the module file) links the module, not §1's GC-root paragraph; (2) 05 §2 "[08] covers reading the path to GC roots": 08 §1 defines the roots, and reading the path in a heap dump is 10's (08 §1 says so); (3) 04 §4 "reference kinds suited to caches are [08]'s subject": reference types are 09's (SYLLABUS delegate; 08 does not teach them); (4) 04 §10 "the JVM's object layout ([08])" can deep-link 08 §2; (4b, found while doing the task) 04 §4 "reference kinds and reachability belong to [08]" and 04 Connections "[08] (weak and soft references behind `WeakHashMap`, …)": reference kinds are 09's; (5) QUALITY-BAR C8: three URLs the 08 module cites are missing from the SOURCES.md 08 block (they are listed only under 06/07): `https://openjdk.org/jeps/471`, `https://openjdk.org/jeps/498`, `https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/nio/ByteBuffer.html`.
- Acceptance: (1) and (2) link `08-jvm-memory-and-class-loading.md#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory` (and (2) also names 10 for the heap-dump path); (3) links `09-jvm-garbage-collection.md`; (4) links 08 §2's anchor; (4b) reachability → 08 §1, reference kinds → 09, and in 04 Connections the weak/soft-references reason moves from the 08 item to the 09 item already beside it; otherwise link text and target only; the C8 comparison script (every `https://` URL in the 08 module appears in the SOURCES.md 08 block) reports 0 missing; rows 5 and 6.
- Done by: S20261206-1201-claudecode-cloud (main session)

### REVIEW-M08 · L
- Status: `done` · Deps: CLOSE-M08 · needs: none
- Files touched: `_meta/reviews/REVIEW-M08.md`, `_meta/TASKS.md` (FIX tasks), `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: RUN.md §4 (independent review); the module file; [M08](modules/M08.md); STYLE-GUIDE; [QUALITY-BAR](QUALITY-BAR.md).
- Acceptance: run in a session different from every `Done by` session of M08's tasks, or by a fresh read-only subagent given only the module path, QUALITY-BAR, STYLE-GUIDE and M08; every finding has a severity, location and fix, and becomes a FIX task or a recorded rejection.
- Done by: S20261206-1801-claudecode-cloud (a fresh read-only general-purpose subagent on sonnet, in a session other than every M08 `Done by`; the main session transcribed its verdict into [REVIEW-M08](reviews/REVIEW-M08.md): CHANGES_REQUIRED, 0 BLOCKER · 0 MAJOR · 4 MINOR · 3 NIT → FIX-M08-01, FIX-M08-02; no rejection)

### FIX-M08-01 · S · Sources, callout labels, glosses and nits (REVIEW-M08 findings 1, 2, 4, 5, 6, 7)
- Status: `done` · Deps: REVIEW-M08 · needs: none
- Files touched: `modules/08-jvm-memory-and-class-loading.md` (lines ~66, 160, 167, 313, 322, 479, 926, 1367, §8 first RSS, Q08.21 prompt), `SOURCES.md` (08 block, new URLs only), `_meta/reviews/REVIEW-M08.md` (Resolutions), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: [REVIEW-M08](reviews/REVIEW-M08.md) (the findings named); the module locations quoted there; STYLE-GUIDE; [QUALITY-BAR](QUALITY-BAR.md).
- Acceptance: C8 script for 08 → 0 missing; `grep -c '^> \*\*Framework vs language\.\*\*'` → 5; each term glossed at first use; row 5 `check-links --planned` exit 0; row 6 row 08 no flag.
- Done by: S20261206-1801-claudecode-cloud (main session; scope widened while doing it: JEP 243 and JEP 377 added to SOURCES for the new glosses)

### FIX-M08-02 · S · Q08.13 reproduction without `Thread.sleep` (REVIEW-M08 finding 3)
- Status: `done` · Deps: REVIEW-M08 · needs: none
- Files touched: `labs/jvm/src/main/java/dev/interview/jvm/m08/outputs/Q08_13.java`, `modules/08-jvm-memory-and-class-loading.md` (Q08.13 Complete/Excerpt of that file only, if quoted), `PROGRESS.md` (row 08 → `done`, added while doing the task), `_meta/reviews/REVIEW-M08.md` (Resolutions), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: [REVIEW-M08](reviews/REVIEW-M08.md) finding 3; `Q08_13.java`; `Q08OutputsTest` (Q08.13 test); the module's Q08.13.
- Acceptance: no `Thread.sleep` in `labs/jvm/src`; threads ordered by a bounded poll on an observable condition; Q08.13 test green in 3 of 3 runs; row 3 `jvm` and row 4 spotless exit 0; module quote byte-identical to the file.
- Done by: S20261206-1801-claudecode-cloud (main session; probe first: no Java-level state tells a thread waiting for class initialization from one about to start it, so the poll reads the thread dump)

### PLAN-M09 · M
- Status: `done` · Deps: G1 (ticked), REVIEW-M08 fixes done · needs: none
- Files touched: `_meta/modules/M09.md`, `modules/09-jvm-garbage-collection.md` (skeleton with `<!-- TASK: <ID> -->` regions, STYLE-GUIDE §2.4), `labs/jvm/**` (m09 smoke test only; the `jvm` Maven module already exists, SYLLABUS §1 row 09), `_meta/TASKS.md` (append SEC, QB, EX, CLOSE, REVIEW tasks), `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: RUN.md §9; SYLLABUS §1 row 09, §4 module 09 checklist (and the 05, 08, 10, 14 checklists for boundaries); STYLE-GUIDE; [QUALITY-BAR](QUALITY-BAR.md); ledger rows targeting 09; the `### Q` headings of modules 01 to 08 and 17; [M08](modules/M08.md) as the shape reference.
- Acceptance: the RUN.md §9 outputs 1 to 4; breadth gate (every SYLLABUS 09 checkbox and every ledger row targeting 09 has a section, a question or a recorded reason); the skeleton has every heading and anchor; Standard checks rows 3 (no Docker needed), 4, 5, 6 pass for `jvm`; SEC, QB, EX, CLOSE tasks appended with inputs, files, `needs:` and acceptance.
- Done by: S20261206-1801-claudecode-cloud (main session; smoke test written first, 3/3 green on the first run, so no red run)

Appended by PLAN-M09 (S20261206-1801-claudecode-cloud). Plan: [M09](modules/M09.md). Shared rules for every task below: write only inside the task's own `<!-- TASK: <ID> -->` region(s) of `modules/09-jvm-garbage-collection.md`, in one edit at the end; lab paths are under `labs/jvm/src/{main,test}/java/dev/interview/jvm/m09/` (main and test mirror each other); `dev.interview.jvm.support.*` are read-only (SYLLABUS §9 decision 23), and an `m09.support` helper is created only by the task that declares it and is read-only afterwards; flag- and collector-dependent behavior runs in a child JVM through `support.ChildJvm` with an explicit small heap and an explicit collector, never by changing the test JVM; GC timing follows M09 §1 "Nondeterminism" (invariants with wide margins kept only if stable over repeated runs, otherwise a dated observation or a Doc claim; never an exact pause time, count or age); HotSpot-specific statements say "in HotSpot" and keep JLS/JVMS requirements apart (M09 header); `SOURCES.md` under a "09 jvm-garbage-collection" heading for every new URL; `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md` for bookkeeping. No task needs Docker or vision. No dependency is added. No length target (SYLLABUS §9 decision 21). Every task that writes Java follows the java-workflow skill where the harness has it; otherwise tests first in the main session.

### SEC-M09-01 · M · §1 Reachability, GC roots and what a collector guarantees
- Status: `done` · Deps: none · needs: none
- Files touched: `modules/09-jvm-garbage-collection.md` (region `SEC-M09-01`), lab `m09/s01/**` (main and test), `m09/support/Collectable.java` (test; created here if built, read-only afterwards: bounded `System.gc()` polling of a `WeakReference`), `SOURCES.md`
- Inputs: [M09](modules/M09.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §1; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JLS, the JVMS, the man pages, the GC Tuning Guide and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M09 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M09 §2 linked, not re-taught; every named test exists and passes (GC-timing tests green in 3 of 3 runs before they are kept); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261207-0001-claudecode-cloud (main session)

### SEC-M09-02 · M · §2 Generations: the generational hypothesis, young and old, minor, major and full collections
- Status: `done` · Deps: SEC-M09-01 · needs: none
- Files touched: `modules/09-jvm-garbage-collection.md` (region `SEC-M09-02`), lab `m09/s02/**`, `SOURCES.md`
- Inputs: [M09](modules/M09.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §2; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JLS, the JVMS, the man pages, the GC Tuning Guide and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M09 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M09 §2 linked, not re-taught; every named test exists and passes (GC-timing tests green in 3 of 3 runs before they are kept); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261207-0601-claudecode-cloud (main session; test and workload written together, then run: green on the first run, so no red run logged)

### SEC-M09-03 · M · §3 Collection algorithms: mark-sweep, mark-compact, copying, concurrent marking and barriers
- Status: `done` · Deps: SEC-M09-02 · needs: none
- Files touched: `modules/09-jvm-garbage-collection.md` (region `SEC-M09-03`), lab `m09/s03/**` (including the `TriColorMarking` model), `SOURCES.md`
- Inputs: [M09](modules/M09.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §3; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JLS, the JVMS, the man pages, the GC Tuning Guide and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M09 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M09 §2 linked, not re-taught; every named test exists and passes (GC-timing tests green in 3 of 3 runs before they are kept); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261207-1201-claudecode-cloud (main session; route: lab models R1 + child JVMs R4)

### SEC-M09-04 · M · §4 HotSpot collectors and how the JVM picks one
- Status: `done` · Deps: SEC-M09-03 · needs: none
- Files touched: `modules/09-jvm-garbage-collection.md` (region `SEC-M09-04`), lab `m09/s04/**`, `VERSIONS.md` (new "Garbage collector JEPs" table in "Feature status notes": only JEPs this task cites, each with status, release and read date), `SOURCES.md`
- Inputs: [M09](modules/M09.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §4; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JLS, the JVMS, the man pages, the GC Tuning Guide and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M09 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M09 §2 linked, not re-taught; every named test exists and passes (GC-timing tests green in 3 of 3 runs before they are kept); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261207-1801-claudecode-cloud (main session)

### SEC-M09-05 · L · §5 G1 in depth: regions, remembered sets, mixed collections and humongous objects
- Status: `done` · Deps: SEC-M09-04 · needs: none
- Files touched: `modules/09-jvm-garbage-collection.md` (region `SEC-M09-05`), lab `m09/s05/**`, `VERSIONS.md` (append rows to the GC JEPs table only), `SOURCES.md`
- Inputs: [M09](modules/M09.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §5; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JLS, the JVMS, the man pages, the GC Tuning Guide and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M09 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M09 §2 linked, not re-taught; every named test exists and passes (GC-timing tests green in 3 of 3 runs before they are kept); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261208-0001-claudecode-cloud (main session; lab code and tests written together after probes, first run red on two test-design faults (dedup probe ended before the background thread ran; `GCPauseIntervalMillis` needs `MaxGCPauseMillis`), fixed, then 3 of 3 green)

### SEC-M09-06 · M · §6 ZGC and Shenandoah: concurrent compaction, load barriers and generational modes
- Status: `done` · Deps: SEC-M09-05 · needs: none
- Files touched: `modules/09-jvm-garbage-collection.md` (region `SEC-M09-06`), lab `m09/s06/**`, `VERSIONS.md` (append rows only), `SOURCES.md`
- Inputs: [M09](modules/M09.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §6; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JLS, the JVMS, the man pages, the GC Tuning Guide and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M09 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M09 §2 linked, not re-taught; every named test exists and passes (GC-timing tests green in 3 of 3 runs before they are kept); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261208-0601-claudecode-cloud (main session; probes first, then lab code and tests together; 34 s06 tests green on the first run and in 3 of 3 runs)

### SEC-M09-07 · M · §7 Reference types, `Cleaner` and the end of finalization
- Status: `done` · Deps: SEC-M09-06 · needs: none
- Files touched: `modules/09-jvm-garbage-collection.md` (region `SEC-M09-07`), lab `m09/s07/**`, `SOURCES.md`
- Inputs: [M09](modules/M09.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §7; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JLS, the JVMS, the man pages, the GC Tuning Guide and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M09 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M09 §2 linked, not re-taught; every named test exists and passes (GC-timing tests green in 3 of 3 runs before they are kept); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261208-1201-claudecode-cloud (main session; sources and probes first, then lab code and tests together; 17 s07 tests green on the first run and the 16 GC-timing ones in 3 of 3 runs)

### SEC-M09-08 · L · §8 Sizing and tuning: heap size, pause goals, containers and GC logs
- Status: `done` · Deps: SEC-M09-07 · needs: none
- Files touched: `modules/09-jvm-garbage-collection.md` (region `SEC-M09-08`), lab `m09/s08/**`, `m09/support/` GC-log line matcher (test; created here if built, read-only afterwards), `SOURCES.md`
- Inputs: [M09](modules/M09.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §8; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JLS, the JVMS, the man pages, the GC Tuning Guide and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M09 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M09 §2 linked, not re-taught; every named test exists and passes (GC-timing tests green in 3 of 3 runs before they are kept); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261208-1801-claudecode-cloud (main session)

### SEC-M09-09 · M · §9 Safepoints and time-to-safepoint
- Status: `done` · Deps: SEC-M09-08 · needs: none
- Files touched: `modules/09-jvm-garbage-collection.md` (region `SEC-M09-09`), lab `m09/s09/**`, `VERSIONS.md` (append rows only), `SOURCES.md`
- Inputs: [M09](modules/M09.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §9; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JLS, the JVMS, the man pages, the GC Tuning Guide and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M09 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M09 §2 linked, not re-taught; every named test exists and passes (GC-timing tests green in 3 of 3 runs before they are kept); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261209-0001-claudecode-cloud (main session)

### QB-M09-01 · M · Q09.01–Q09.07
- Status: `done` · Deps: SEC-M09-01, -02, -03 · needs: none
- Files touched: `modules/09-jvm-garbage-collection.md` (region `QB-M09-01`), lab `m09/outputs/**` (main `Q09_mm` classes and their tests in `Q09OutputsTest`), `SOURCES.md`
- Inputs: [M09](modules/M09.md) §5 rows Q09.01–Q09.07 and §3 (ledger rows and their Notes); STYLE-GUIDE §5, §7.3–7.5; [QUALITY-BAR](QUALITY-BAR.md) C, D; the sections each question drills.
- Acceptance: each question keeps the skeleton's anchor and heading, has a `<!-- ledger: … -->` line where M09 §5 lists rows (primary, secondary and duplicate IDs, and fixes the source errors in those rows' Notes), a prompt between the heading and `<details>`, and all five answer parts (QUALITY-BAR D1); every `Output` answer asserted by a test whose `@DisplayName` starts with its ID; Production scenario answers follow D9 and do not repeat a section callout; each answer answers its question and links its section for the mechanism (no re-teaching); every non-trivial snippet preceded by its approach and numbered steps; terms glossed or linked at first use; follow-ups answered; Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261209-0601-claudecode-cloud (main session)

### HOUSE-15 · S · M09 §2 names table: ZGC does log "Major Collection" (found by QB-M09-01)
- Status: `done` · Deps: QB-M09-01 · needs: none
- Files touched: `modules/09-jvm-garbage-collection.md` (§2 "The names of the collections" table, row Major, last cell; region `SEC-M09-02` text only), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: 09 §2 table (row "Major"), 09 §6 "Generations in ZGC" paragraph and its log block, [Q09.06](../modules/09-jvm-garbage-collection.md#q09-06), `ZgcCycleTest` (asserts `Major Collection (`).
- Finding: §2's table says "no HotSpot log line is called 'major'", but generational ZGC logs `Major Collection (<cause>)` for a collection of both generations (§6 shows it, `ZgcCycleTest` asserts it, and QB-M09-01 observed it again on 2026-12-09 with JDK 25.0.5.1). The row's "What it collects" and "Pause" cells stay; only the "Where the word appears" cell is wrong.
- Acceptance: the cell reads, in substance, "tools and blog posts; in HotSpot's logs only generational ZGC's `Major Collection` (both generations, mostly concurrent, §6)" with `[Lab: ZgcCycleTest]`; the "Major is the ambiguous one" paragraph stays consistent with Q09.06; Standard checks rows 5 and 6 for 09.
- Done by: S20261209-0601-claudecode-cloud (main session)

### QB-M09-02 · M · Q09.08–Q09.15
- Status: `done` · Deps: SEC-M09-03, -04, -05, -08 · needs: none
- Files touched: `modules/09-jvm-garbage-collection.md` (region `QB-M09-02`), lab `m09/outputs/**` (main `Q09_mm` classes and their tests in `Q09OutputsTest`), `SOURCES.md`
- Inputs: [M09](modules/M09.md) §5 rows Q09.08–Q09.15 and §3 (ledger rows and their Notes); STYLE-GUIDE §5, §7.3–7.5; [QUALITY-BAR](QUALITY-BAR.md) C, D; the sections each question drills.
- Acceptance: each question keeps the skeleton's anchor and heading, has a `<!-- ledger: … -->` line where M09 §5 lists rows (primary, secondary and duplicate IDs, and fixes the source errors in those rows' Notes), a prompt between the heading and `<details>`, and all five answer parts (QUALITY-BAR D1); every `Output` answer asserted by a test whose `@DisplayName` starts with its ID; Production scenario answers follow D9 and do not repeat a section callout; each answer answers its question and links its section for the mechanism (no re-teaching); every non-trivial snippet preceded by its approach and numbered steps; terms glossed or linked at first use; follow-ups answered; Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261209-1201-claudecode-cloud (main session)

### QB-M09-03 · M · Q09.16–Q09.22
- Status: `done` · Deps: SEC-M09-06, -07, -08 · needs: none
- Files touched: `modules/09-jvm-garbage-collection.md` (region `QB-M09-03`), lab `m09/outputs/**` (main `Q09_mm` classes and their tests in `Q09OutputsTest`), `SOURCES.md`
- Inputs: [M09](modules/M09.md) §5 rows Q09.16–Q09.22 and §3 (ledger rows and their Notes); STYLE-GUIDE §5, §7.3–7.5; [QUALITY-BAR](QUALITY-BAR.md) C, D; the sections each question drills.
- Acceptance: each question keeps the skeleton's anchor and heading, has a `<!-- ledger: … -->` line where M09 §5 lists rows (primary, secondary and duplicate IDs, and fixes the source errors in those rows' Notes), a prompt between the heading and `<details>`, and all five answer parts (QUALITY-BAR D1); every `Output` answer asserted by a test whose `@DisplayName` starts with its ID; Production scenario answers follow D9 and do not repeat a section callout; each answer answers its question and links its section for the mechanism (no re-teaching); every non-trivial snippet preceded by its approach and numbered steps; terms glossed or linked at first use; follow-ups answered; Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261209-1801-claudecode-cloud (main session)

### QB-M09-04 · M · Q09.23–Q09.28
- Status: `done` · Deps: SEC-M09-08, -09 · needs: none
- Files touched: `modules/09-jvm-garbage-collection.md` (region `QB-M09-04`), lab `m09/outputs/**` (main `Q09_mm` classes and their tests in `Q09OutputsTest`), `SOURCES.md`
- Inputs: [M09](modules/M09.md) §5 rows Q09.23–Q09.28 and §3 (ledger rows and their Notes); STYLE-GUIDE §5, §7.3–7.5; [QUALITY-BAR](QUALITY-BAR.md) C, D; the sections each question drills.
- Acceptance: each question keeps the skeleton's anchor and heading, has a `<!-- ledger: … -->` line where M09 §5 lists rows (primary, secondary and duplicate IDs, and fixes the source errors in those rows' Notes), a prompt between the heading and `<details>`, and all five answer parts (QUALITY-BAR D1); every `Output` answer asserted by a test whose `@DisplayName` starts with its ID; Production scenario answers follow D9 and do not repeat a section callout; each answer answers its question and links its section for the mechanism (no re-teaching); every non-trivial snippet preceded by its approach and numbered steps; terms glossed or linked at first use; follow-ups answered; Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261210-0001-claudecode-cloud (main session)

### EX-M09-01 · M · Ex09.1 · A GC-log summarizer
- Status: `done` · Deps: SEC-M09-02, -05, -08 · needs: none
- Files touched: `modules/09-jvm-garbage-collection.md` (region `EX-M09-01`), lab `m09/ex1/**` (main: starting code if any, and the solution; test: one test per criterion), `SOURCES.md`
- Inputs: [M09](modules/M09.md) §6 row Ex09.1; STYLE-GUIDE §7.1, §8.1; [QUALITY-BAR](QUALITY-BAR.md) E; the sections it uses.
- Acceptance: QUALITY-BAR E1 anatomy; every M09 §6 criterion has a test `@DisplayName("Ex09.1 · …")` and every such test maps to a criterion (E2); a criterion that depends on GC timing keeps the fallback M09 §6 states if it is not green in 3 of 3 runs; the solution follows STYLE-GUIDE §7.1 (E4); Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261210-0601-claudecode-cloud (main session)

### EX-M09-02 · M · Ex09.2 · Retire a finalizer: `AutoCloseable` plus a `Cleaner` safety net
- Status: `done` · Deps: SEC-M09-01, -07 · needs: none
- Files touched: `modules/09-jvm-garbage-collection.md` (region `EX-M09-02`), lab `m09/ex2/**` (main: starting code if any, and the solution; test: one test per criterion), `SOURCES.md`
- Inputs: [M09](modules/M09.md) §6 row Ex09.2; STYLE-GUIDE §7.1, §8.1; [QUALITY-BAR](QUALITY-BAR.md) E; the sections it uses.
- Acceptance: QUALITY-BAR E1 anatomy; every M09 §6 criterion has a test `@DisplayName("Ex09.2 · …")` and every such test maps to a criterion (E2); a criterion that depends on GC timing keeps the fallback M09 §6 states if it is not green in 3 of 3 runs; the solution follows STYLE-GUIDE §7.1 (E4); Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261210-0856-claudecode-cloud (main session)

### EX-M09-03 · M · Ex09.3 · Find and remove humongous allocations
- Status: `done` · Deps: SEC-M09-02, -05, -08 · needs: none
- Files touched: `modules/09-jvm-garbage-collection.md` (region `EX-M09-03`), lab `m09/ex3/**` (main: starting code if any, and the solution; test: one test per criterion), `SOURCES.md`
- Inputs: [M09](modules/M09.md) §6 row Ex09.3; STYLE-GUIDE §7.1, §8.1; [QUALITY-BAR](QUALITY-BAR.md) E; the sections it uses.
- Acceptance: QUALITY-BAR E1 anatomy; every M09 §6 criterion has a test `@DisplayName("Ex09.3 · …")` and every such test maps to a criterion (E2); a criterion that depends on GC timing keeps the fallback M09 §6 states if it is not green in 3 of 3 runs; the solution follows STYLE-GUIDE §7.1 (E4); Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261210-0927-claudecode-cloud (main session)

### CLOSE-M09 · M
- Status: `done` · Deps: every SEC, QB and EX task of M09 · needs: none
- Files touched: `modules/09-jvm-garbage-collection.md` (the three `CLOSE-M09` regions: Summary, Check your understanding, Connections), `PROGRESS.md` (row 09), `_meta/sources/*.md` (status `written` for every primary row of M09 §3), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: the whole module; [M09](modules/M09.md) §2, §3; STYLE-GUIDE §2.3, §9; [QUALITY-BAR](QUALITY-BAR.md) (all items).
- Acceptance: QUALITY-BAR F1–F4 and every other item checked with its command, one line per item in the LOG; `grep -c 'TASK:' modules/09-jvm-garbage-collection.md` prints 0; every ledger row of M09 §3 whose primary target is 09 is `written` with its question or section (secondary rows untouched); every incoming promise listed in M09 §2 lands on a section or question of 09 that answers it, or a HOUSE task is queued to narrow or fix those links (as HOUSE-14 did for 08); the SOURCES.md 09 block holds every URL of the module; Standard checks row 8 (full build, `-DexcludedGroups=docker` if Docker is absent) plus rows 4, 5, 6; module-stats row 09 has no flag.
- Done by: S20261210-1003-claudecode-cloud (main session)

### HOUSE-16 · S · Incoming links to 09 narrowed to their sections (found by CLOSE-M09)
- Status: `done` · Deps: CLOSE-M09 · needs: none
- Files touched: `modules/01-java-oop-fundamentals.md`, `modules/02-java-equality-immutability-records.md`, `modules/04-java-collections-internals.md`, `modules/05-java-lambdas-streams-optional.md`, `modules/06-java-exceptions-strings-io.md`, `modules/07-java-modern-language-features.md`, `modules/08-jvm-memory-and-class-loading.md` (link targets and link text only, at the sentences listed below), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: [M09](modules/M09.md) §2 "Incoming promises"; the 09 section headings; the sentences below (line numbers as of 2026-12-10; find each by its quoted words if they moved).
- Finding: every in-text link into 09 from modules 01–08 targets the module file without an anchor. CLOSE-M09 checked each promise against the module: every one lands on a section that answers it (none is broken or unanswered), so only the targets need narrowing. Section anchors: §1 `#1-reachability-gc-roots-and-what-a-collector-guarantees`, §2 `#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections`, §4 `#4-hotspot-collectors-and-how-the-jvm-picks-one`, §5 `#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects`, §6 `#6-zgc-and-shenandoah-concurrent-compaction-load-barriers-and-generational-modes`, §7 `#7-reference-types-cleaner-and-the-end-of-finalization`.
  - → §7: 01 §7 l.737 (`finalize()` "may run late or never"); 04 §4 l.552 ("reference kinds to [09]"); 04 §4 l.646 ("reference kinds suited to caches"); 08 §1 l.1627 ("reference types are [09]").
  - → §2: 01 §13 l.1538 ("allocation is covered in [09]"); 02 §5 l.709 and l.808 ("Measure … ([09])", allocation pressure); 04 §10 l.1465 ("high live heap and frequent collections"); 05 §6 l.861 ("young-generation garbage"); 08 §2 l.211 ("how the age bits drive promotion"); 08 §2 l.315 ("per-object overhead turns into collector work"); 08 §3 l.473 ("the young generation fills faster"); 08 l.1746 ("Promotion is [09]"); 08 l.1912 ("proportional to how much survives"); 08 l.3615 ("fewer and shorter collections").
  - → §1: 06 §4 l.493 (`OutOfMemoryError` table row); 08 §1 l.34 ("the garbage collector, [09]"); 08 §1 l.62 ("How collectors trace from the roots, and the reference types that weaken a link, are [09]": link §1, and add a second link `[09 § 7]` on "reference types"); 08 l.1623 ("The collector only reads live frames, as the roots"); 08 l.1895 ("a collection, and in the end an `OutOfMemoryError`").
  - → §4: 07 §1 l.56 ("Garbage collectors themselves are [09]"); 07 §1 l.96 ("Garbage-collector changes over the same releases"); 07 l.1742, l.1845, l.3493 (collector defaults and tuning flags that changed).
  - → §5: 06 §6 l.746 (string deduplication "arrived with G1 in 8u20"); 08 l.1918 ("How each collector places very large objects (G1 handles them specially)").
  - → §6: 08 §2 l.313 (ZGC, "scalable low-latency" collector).
  - Unchanged (module-level by design): 04 Connections l.3464, 07 Connections l.4371, 08 header `Leads to` l.5, 08 Connections `Read next` l.4009.
- Acceptance: each listed link targets its section anchor (link text `09 § N`, as HOUSE-14 did); nothing else in those sentences changes except the second link of 08 l.62; `grep -c '09-jvm-garbage-collection.md)' modules/0[1-8]*.md` counts only the four unchanged links; Standard checks rows 5 and 6.
- Done by: S20261210-1013-claudecode-cloud (main session)

### HOUSE-17 · S · `ShenandoahCycleTest` degenerated-cycle child can thrash past its 60 s limit (found by CLOSE-M09)
- Status: `done` · Deps: CLOSE-M09 · needs: none
- Files touched: `labs/jvm/src/test/java/dev/interview/jvm/m09/s06/ShenandoahCycleTest.java` (the `degeneratedCycles_withoutHeadroom` test only), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: the test and `m09/s06/LiveSetChurn` (read-only main); `support.ChildJvm` (read-only, 60 s limit); 09 §6 text that cites the test (must stay true).
- Finding: in CLOSE-M09's first full build (2026-12-10, row 8 without Docker, 4 CPUs) `degeneratedCycles_withoutHeadroom` failed with `IllegalStateException: dev.interview.jvm.m09.s06.LiveSetChurn did not finish in 60 s` (`-XX:+UseShenandoahGC -Xmx128m`, 40 MB live, 2,000 MB allocated). The same test passed in 2.5 s in two standalone runs right after, and in every earlier full build, so the child sometimes thrashes in degenerated and full cycles instead of finishing. The claim it proves (degenerated cycles without headroom) is not in doubt; the workload is too long for its failure mode.
- Acceptance: the child does far less allocation once degeneration is proven (for example a smaller total for the 128 MB run, enough to log `Pause Degenerated GC (` in 3 of 3 manual runs), same assertions; the test passes in 10 of 10 consecutive `surefire:test -Dtest='ShenandoahCycleTest'` runs and in one full row-8 build; spotless (row 4); 09 §6 still matches what the test shows.
- Done by: S20261210-1013-claudecode-cloud (main session)

### REVIEW-M09 · L
- Status: `done` · Deps: CLOSE-M09 · needs: none
- Files touched: `_meta/reviews/REVIEW-M09.md`, `_meta/TASKS.md` (FIX tasks), `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: RUN.md §4 (independent review); the module file; [M09](modules/M09.md); STYLE-GUIDE; [QUALITY-BAR](QUALITY-BAR.md).
- Acceptance: run in a session different from every `Done by` session of M09's tasks, or by a fresh read-only subagent given only the module path, QUALITY-BAR, STYLE-GUIDE and M09; every finding has a severity, location and fix, and becomes a FIX task or a recorded rejection.
- Done by: S20261210-1013-claudecode-cloud (a fresh read-only general-purpose subagent on sonnet, in a session other than every M09 module-task `Done by`; the main session transcribed its verdict into [REVIEW-M09](reviews/REVIEW-M09.md): CHANGES_REQUIRED, 0 BLOCKER · 0 MAJOR · 5 MINOR · 2 NIT → FIX-M09-01, FIX-M09-02, FIX-M09-03; no rejection)

### FIX-M09-01 · S · Prose fixes from REVIEW-M09 (findings 1, 2, 4, 6, 7)
- Status: `done` · Deps: REVIEW-M09 · needs: none
- Files touched: `modules/09-jvm-garbage-collection.md`, `SOURCES.md` (09 block, only if a new URL is cited), `_meta/reviews/REVIEW-M09.md` (Resolutions), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: [REVIEW-M09](reviews/REVIEW-M09.md) findings 1, 2, 4, 6, 7; STYLE-GUIDE §3, §4.2, §6; the lines named there (find them by their quoted words if they moved).
- Acceptance: JEP 522/523 appear only in Version notes (`grep -n 'JEP 52[23]'` lines all inside `Version notes` callouts or the Sources lines of those sections); no "costs little"/"cheap enough" without a basis; stop-the-world, p99, JIT glossed at first use with links; Summary and Q09.12 Short answer say "aims at about 2048 regions" with the size clamp; each deprecated/removed marker at first mention; Standard checks rows 5 and 6.
- Done by: S20261210-1201-claudecode-cloud (main session)

### FIX-M09-02 · M · `ExplicitGCInvokesConcurrent` is not G1-only (REVIEW-M09 finding 3)
- Status: `done` · Deps: REVIEW-M09 · needs: none
- Files touched: `modules/09-jvm-garbage-collection.md` (§1 l.72 and l.181 sentences), `labs/jvm/src/test/java/dev/interview/jvm/m09/s01/ExplicitGcTest.java` (one new test), `SOURCES.md` (09 block, if a source URL is added), `_meta/reviews/REVIEW-M09.md` (Resolutions), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: REVIEW-M09 finding 3; `ExplicitGcTest`; `support.PrintedFlags`; HotSpot `jdk-25-ga` Shenandoah sources (find where the heuristics set the flag ergonomically, for a `[Src:]` tag if found).
- Acceptance: a test asserts `ExplicitGCInvokesConcurrent` is `true` under `-XX:+UseShenandoahGC` and `false` under Serial, Parallel, ZGC (Shenandoah part assumption-skipped if the JDK lacks it), green in 3 of 3 runs; l.181 and l.72 corrected with `[Lab:]` (and `[Src:]` if found); the G1 statements stay; Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261210-1201-claudecode-cloud (main session)

### FIX-M09-03 · S · `UnloadProbe` paces with `Thread.sleep` (REVIEW-M09 finding 5)
- Status: `done` · Deps: REVIEW-M09 · needs: none
- Files touched: `labs/jvm/src/test/java/dev/interview/jvm/m09/s04/UnloadProbe.java`, `_meta/reviews/REVIEW-M09.md` (Resolutions), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: REVIEW-M09 finding 5; `UnloadProbe`, its test (`CollectorSelectionTest` or the §4 unload test), `s07/GcPolling` (pattern, read-only); 09 §4 text citing the unload test (must stay true).
- Acceptance: no `Thread.sleep` in `UnloadProbe`; the wait is a bounded condition (for example `ReferenceQueue.remove(timeout)` between `System.gc()` requests); the unload test passes in 5 of 5 runs under every collector it runs; `grep -rn Thread.sleep labs/jvm/src/test/java/dev/interview/jvm/m09` → 0; Standard checks rows 3, 4.
- Done by: S20261210-1201-claudecode-cloud (main session)

### PLAN-M10 · M
- Status: `done` · Deps: G1 (ticked), REVIEW-M09 fixes done · needs: none
- Files touched: `_meta/modules/M10.md`, `modules/10-jvm-performance-and-troubleshooting.md` (skeleton with `<!-- TASK: <ID> -->` regions, STYLE-GUIDE §2.4), `labs/jvm/pom.xml` (JMH 1.37, test scope, and its annotation processor for test compilation), `labs/jvm/src/test/java/dev/interview/jvm/m10/smoke/**` (smoke test), `VERSIONS.md` (JMH row in the Version table), `_meta/TASKS.md` (append SEC, QB, EX, CLOSE, REVIEW tasks), `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: RUN.md §9; SYLLABUS §1 row 10, §4 module 10 checklist (and the 08, 09, 11, 12, 13, 14, 21, 44, 49, 54 checklists for boundaries); STYLE-GUIDE; [QUALITY-BAR](QUALITY-BAR.md); ledger rows targeting 10; the `### Q` headings of modules 01 to 09 and 17; [M09](modules/M09.md) as the shape reference; every planned link into 10 from modules 01 to 09.
- Acceptance: the RUN.md §9 outputs 1 to 4; breadth gate (every SYLLABUS 10 checkbox and every ledger row targeting 10 has a section, a question or a recorded reason); the skeleton has every heading and anchor; Standard checks rows 3 (no Docker needed), 4, 5, 6 pass for `jvm`; SEC, QB, EX, CLOSE tasks appended with inputs, files, `needs:` and acceptance.
- Done by: S20261210-1801-claudecode-cloud (main session; smoke test and JMH setup written together, green on the first run, then 3 of 3)

Appended by PLAN-M10 (S20261210-1801-claudecode-cloud). Plan: [M10](modules/M10.md). Shared rules for every task below: write only inside the task's own `<!-- TASK: <ID> -->` region(s) of `modules/10-jvm-performance-and-troubleshooting.md`, in one edit at the end; lab paths are under `labs/jvm/src/{main,test}/java/dev/interview/jvm/m10/` (main and test mirror each other; benchmarks live in test sources); `dev.interview.jvm.support.*` are read-only (SYLLABUS §9 decision 23), and `m10.support` (`JdkTool`, `RunningJvm`) is created only by SEC-M10-05 and read-only afterwards; flag-dependent behavior runs in a child JVM through `support.ChildJvm` (or `m10.support.RunningJvm` for JDK tools) with an explicit small heap, never by changing the test JVM; children that print much log to a file in a `@TempDir` (`ChildJvm` reads its pipe only after exit); JIT, timing and benchmark results follow M10 §1 "Nondeterminism" (invariants kept only if green in 3 of 3 runs, otherwise a dated observation or a Doc claim; never a speed ratio, an exact compile id or a timestamp); the native-thread `OutOfMemoryError` is never provoked; HotSpot-specific statements say "in HotSpot" and third-party tools (async-profiler, Eclipse MAT, JMC) get pointers whose claims come only from their own documentation (M10 header); `SOURCES.md` under a "10 jvm-performance-and-troubleshooting" heading for every new URL; `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md` for bookkeeping. No task needs Docker or vision. JMH 1.37 (test scope) is the only dependency, added by PLAN-M10. No length target (SYLLABUS §9 decision 21). Every task that writes Java follows the java-workflow skill where the harness has it; otherwise tests first in the main session.

### SEC-M10-01 · M · §1 How the JVM runs your code: the interpreter, C1, C2 and tiered compilation
- Status: `done` · Deps: none · needs: none
- Files touched: `modules/10-jvm-performance-and-troubleshooting.md` (region `SEC-M10-01`), lab `m10/s01/**`, `VERSIONS.md` (creates the "JIT, start-up and diagnostics JEPs" table in "Feature status notes" with JEPs 165, 197, 295, 317, 410, 544: status, release, read date), `SOURCES.md`
- Inputs: [M10](modules/M10.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §1; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources; the JMH 1.37 `-sources.jar` from Maven Central for JMH claims; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JVMS, the tool man pages, the Troubleshooting Guide and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M10 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M10 §2 linked, not re-taught; every named test exists and passes (JIT-, timing- and benchmark-dependent tests green in 3 of 3 runs before they are kept, per M10 §1 "Nondeterminism"); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261211-0001-claudecode-cloud (main session; tests first, then the two main classes; JIT-dependent tests green 3 of 3)

### SEC-M10-02 · M · §2 What the JIT does: inlining, devirtualization, intrinsics and deoptimization
- Status: `done` · Deps: SEC-M10-01 · needs: none
- Files touched: `modules/10-jvm-performance-and-troubleshooting.md` (region `SEC-M10-02`), lab `m10/s02/**`, `SOURCES.md`
- Inputs: [M10](modules/M10.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §2; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources; the JMH 1.37 `-sources.jar` from Maven Central for JMH claims; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JVMS, the tool man pages, the Troubleshooting Guide and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M10 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M10 §2 linked, not re-taught; every named test exists and passes (JIT-, timing- and benchmark-dependent tests green in 3 of 3 runs before they are kept, per M10 §1 "Nondeterminism"); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261211-0601-claudecode-cloud (main session; tests first, then the two main classes; JIT-dependent tests green 5 of 5)

### SEC-M10-03 · M · §3 Warm-up and start-up: class data sharing and the ahead-of-time cache
- Status: `done` · Deps: SEC-M10-02 · needs: none
- Files touched: `modules/10-jvm-performance-and-troubleshooting.md` (region `SEC-M10-03`), lab `m10/s03/**`, `VERSIONS.md` (append JEPs 310, 341, 350, 483, 514, 515 to the JEPs table only), `SOURCES.md`
- Inputs: [M10](modules/M10.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §3; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources; the JMH 1.37 `-sources.jar` from Maven Central for JMH claims; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JVMS, the tool man pages, the Troubleshooting Guide and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M10 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M10 §2 linked, not re-taught; every named test exists and passes (JIT-, timing- and benchmark-dependent tests green in 3 of 3 runs before they are kept, per M10 §1 "Nondeterminism"); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261211-1201-claudecode-cloud (main session; parser test first, then the main class; child-JVM tests green 4 of 4)

### SEC-M10-04 · M · §4 Microbenchmarking with JMH, and why naive timing lies
- Status: `done` · Deps: SEC-M10-03 · needs: none
- Files touched: `modules/10-jvm-performance-and-troubleshooting.md` (region `SEC-M10-04`), lab `m10/s04/**` (benchmarks in test sources), `SOURCES.md`
- Inputs: [M10](modules/M10.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §4; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources; the JMH 1.37 `-sources.jar` from Maven Central for JMH claims; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JVMS, the tool man pages, the Troubleshooting Guide and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M10 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M10 §2 linked, not re-taught; every named test exists and passes (JIT-, timing- and benchmark-dependent tests green in 3 of 3 runs before they are kept, per M10 §1 "Nondeterminism"); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261211-1801-claudecode-cloud (main session; benchmarks and tests first, then the prose; JMH-dependent tests green 3 of 3)

### SEC-M10-05 · L · §5 The diagnostic command-line tools: `jcmd`, `jstack`, `jmap`, `jstat` and `jinfo`
- Status: `done` · Deps: SEC-M10-04 · needs: none
- Files touched: `modules/10-jvm-performance-and-troubleshooting.md` (region `SEC-M10-05`), lab `m10/s05/**`, `m10/support/JdkTool.java` and `m10/support/RunningJvm.java` (test; created here, read-only afterwards), `SOURCES.md`
- Inputs: [M10](modules/M10.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §5; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources; the JMH 1.37 `-sources.jar` from Maven Central for JMH claims; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JVMS, the tool man pages, the Troubleshooting Guide and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M10 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M10 §2 linked, not re-taught; every named test exists and passes (JIT-, timing- and benchmark-dependent tests green in 3 of 3 runs before they are kept, per M10 §1 "Nondeterminism"); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261212-0001-claudecode-cloud (main session; parser tests and R6/R1 tests first, then the prose; the 24 §5 tests green 3 of 3)

### SEC-M10-06 · M · §6 Profiling with JDK Flight Recorder and Mission Control
- Status: `done` · Deps: SEC-M10-05 · needs: none
- Files touched: `modules/10-jvm-performance-and-troubleshooting.md` (region `SEC-M10-06`), lab `m10/s06/**`, `VERSIONS.md` (append JEPs 328, 349, 509, 518, 520 to the JEPs table only), `SOURCES.md`
- Inputs: [M10](modules/M10.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §6; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources; the JMH 1.37 `-sources.jar` from Maven Central for JMH claims; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JVMS, the tool man pages, the Troubleshooting Guide and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M10 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M10 §2 linked, not re-taught; every named test exists and passes (JIT-, timing- and benchmark-dependent tests green in 3 of 3 runs before they are kept, per M10 §1 "Nondeterminism"); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261212-0601-claudecode-cloud (main session)

### SEC-M10-07 · M · §7 Thread dumps: states, deadlocks and contention
- Status: `done` · Deps: SEC-M10-06 · needs: none
- Files touched: `modules/10-jvm-performance-and-troubleshooting.md` (region `SEC-M10-07`), lab `m10/s07/**`, `SOURCES.md`
- Inputs: [M10](modules/M10.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §7; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources; the JMH 1.37 `-sources.jar` from Maven Central for JMH claims; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JVMS, the tool man pages, the Troubleshooting Guide and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M10 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M10 §2 linked, not re-taught; every named test exists and passes (JIT-, timing- and benchmark-dependent tests green in 3 of 3 runs before they are kept, per M10 §1 "Nondeterminism"); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261212-1201-claudecode-cloud (main session)

### SEC-M10-08 · L · §8 Heap dumps and memory leaks: capture, dominator trees and retained size
- Status: `done` · Deps: SEC-M10-07 · needs: none
- Files touched: `modules/10-jvm-performance-and-troubleshooting.md` (region `SEC-M10-08`), lab `m10/s08/**`, `SOURCES.md`
- Inputs: [M10](modules/M10.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §8; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources; the JMH 1.37 `-sources.jar` from Maven Central for JMH claims; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JVMS, the tool man pages, the Troubleshooting Guide and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M10 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M10 §2 linked, not re-taught; every named test exists and passes (JIT-, timing- and benchmark-dependent tests green in 3 of 3 runs before they are kept, per M10 §1 "Nondeterminism"); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261212-1801-claudecode-cloud (main session)

### SEC-M10-09 · M · §9 `OutOfMemoryError` kinds and what each one means
- Status: `done` · Deps: SEC-M10-08 · needs: none
- Files touched: `modules/10-jvm-performance-and-troubleshooting.md` (region `SEC-M10-09`), lab `m10/s09/**`, `SOURCES.md`
- Inputs: [M10](modules/M10.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §9; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources; the JMH 1.37 `-sources.jar` from Maven Central for JMH claims; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JVMS, the tool man pages, the Troubleshooting Guide and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M10 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M10 §2 linked, not re-taught; every named test exists and passes (JIT-, timing- and benchmark-dependent tests green in 3 of 3 runs before they are kept, per M10 §1 "Nondeterminism"); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261213-0001-claudecode-cloud (main session)

### HOUSE-20 · S · `CodeCacheTest.fullCodeCache_disablesTheCompiler` fails in one full `jvm` build per session (found by SEC-M10-09)
- Status: `done` · Deps: none · needs: none
- Files touched: `labs/jvm/src/test/java/dev/interview/jvm/m10/s01/CodeCacheTest.java` (the `fullCodeCache_disablesTheCompiler` test only) and, if needed, the test-side child main `labs/jvm/src/test/java/dev/interview/jvm/m10/s01/CodeCacheFiller.java`; `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: the test and `CodeCacheFiller`; `support.ChildJvm` (read-only, 60 s limit); 10 §1 text that cites the test (must stay true: the "CodeCache is full. Compiler has been disabled." lines and `Compilation: disabled`).
- Finding: in four consecutive sessions (SEC-M10-06 to SEC-M10-09) one full row-3 build failed only this test (in S20261213-0001 the second of three), at `CodeCacheTest.java:79`: the child (`-XX:ReservedCodeCacheSize=3m`, 400 generated classes) printed `classes 155` and exited 0 without the "CodeCache is full" warning, so the cache did not fill while the other test JVMs loaded the 4 CPUs. Alone it passed 3 of 3 runs (S20261213-0001), and the next full build passed. The claim is not in doubt; the workload's margin is too small under load.
- Acceptance: the child fills the 3 MB cache with a clear margin under load (for example more generated classes or more calls per class, or a smaller `ReservedCodeCacheSize` if the JVM accepts it), same assertions; the test passes in 10 of 10 consecutive `-Dtest='CodeCacheTest'` runs and in two consecutive full row-3 builds; spotless (row 4); 10 §1 still matches what the test shows.
- Done by: S20261213-0601-claudecode-cloud (main session). The child now stops when the `Compiler.codecache` diagnostic command (DiagnosticCommand MBean, in process) reports `Compilation: disabled`, instead of after 10 classes without pool growth, which ended early when loaded compiler threads lagged; fills the 3 MB cache in about 3 s alone (137–146 classes in ~5.8 s with 6 CPU burners). 10 of 10 targeted runs green; green in all 5 full row-3 builds of the session.

### HOUSE-21 · S · `TieredCompilationTest.hotMethod_goesFromTier3ToTier4` fails under load (found by HOUSE-20)
- Status: `done` · Deps: none · needs: none
- Files touched: `labs/jvm/src/test/java/dev/interview/jvm/m10/s01/TieredCompilationTest.java` (that test only), `modules/10-jvm-performance-and-troubleshooting.md` (10 §1: the sentence before the test excerpt and the excerpt), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Finding: the first full row-3 build of S20261213-0601 failed this test: installed tiers `[2, 4]` instead of `[3, 4]`. Reproduced with 8 CPU burners in 2 of 5 manual runs (tier 2 → tier 4, tier-2 code made not entrant). HotSpot jdk-25-ga `CompilationPolicy::select_task` turns a queued tier-3 task into tier 2 when the method's profile already meets the tier-4 thresholds once C1 picks it up.
- Acceptance: the test asserts the permitted set (`[3, 4]`, `[2, 4]`, `[2, 3, 4]`) and that exactly the C1 versions are retired; 10 §1 explains the tier-2 start with its source and the excerpt matches the file; targeted runs green 4 of 4 (one with 8 CPU burners); full row-3 builds green for this test; spotless (row 4); rows 5, 6.
- Done by: S20261213-0601-claudecode-cloud (main session). Test renamed `hotMethod_goesFromC1ToTier4`.

### HOUSE-22 · S · `Q09OutputsTest.q09_28_riskLoopDelaysTheSafepoint` failed once in a full `jvm` build (found by HOUSE-20)
- Status: `done` · Deps: none · needs: none
- Files touched: `labs/jvm/src/test/java/dev/interview/jvm/m09/outputs/Q09OutputsTest.java` (the `q09_28_*` tests only) and, if needed, `labs/jvm/src/main/java/dev/interview/jvm/m09/outputs/Q09_28.java`; 09 Q09.28 only if what the test shows changes (FIX-style edit, logged); `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Finding: in S20261213-0601 the fourth of five full row-3 builds failed only this test (1 of 686); the build log was overwritten before the failing assertion was read, and 4 targeted runs with 6 CPU burners passed. Candidate assertions: `reachingShare() > 0.9`, `pause.millis() * 10 < totalNanos`, `prompt.reachingNanos() * 10 < late.reachingNanos()` (each depends on how loaded the machine is).
- Acceptance: each assertion carries an `.as(...)` description that prints the safepoint and pause lines, so a failure shows its values; the failing assertion identified (run full row-3 builds until it fails, at most 5, or reason from the margins), and its threshold or workload changed so the claim of Q09.28 still holds with a clear margin under load (or the test asserts the permitted set); 09 Q09.28 still matches; targeted runs green 5 of 5 (two with CPU burners) and two consecutive full row-3 builds green; spotless (row 4).
- Done by: S20261213-1201-claudecode-cloud (main session)

### HOUSE-23 · S · `DevirtualizationTest.newReceiverClass_trapsAndRecompiles` (10 §2) failed once in a full `jvm` build (found by HOUSE-22)
- Status: `done` · Deps: none · needs: none
- Files touched: `labs/jvm/src/test/java/dev/interview/jvm/m10/s02/DevirtualizationTest.java` (that test only) and, if needed, the child main `CallSiteProbe` (`m10/s02`); 10 §2 only if what the test shows changes (FIX-style edit, logged); `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Finding: in S20261213-1201 the first of three full row-3 builds failed only this test (1 of 687): after the switch to three receiver classes, the uncommon trap (`class_check`) and `made not entrant: uncommon trap` lines were present, but no line showed `total` installed again at tier 4 before the child exited (the second `anySatisfy`). Likely cause: under build load, C2's recompilation of `total` had not finished when the probe ended. The `TtspProbe` child of 09 §9 uses the same "fixed warm-up count, then measure" pattern as the old `Q09_28` and may need the same C2-installed wait (check while here; record, do not change unless it fails).
- Acceptance: the probe keeps calling `total` after the switch until a tier-4 recompilation is seen (for example by polling `Compiler.codelist` through the DiagnosticCommand MBean, as `Q09_28` does since HOUSE-22) or a bounded timeout, and the test's failure message prints the compilation lines; 10 §2 still matches; targeted runs green 5 of 5 (two with CPU burners) and two consecutive full row-3 builds green; spotless (row 4).
- Done by: S20261213-1801-claudecode-cloud (main session). `CallSiteProbe` waits for C2 code via `Compiler.codelist` before and after the switch (60 s bounds); the test's failure message lists the `total` lines after the switch; 10 §2 excerpt synced. Targeted runs 5 of 5 green (runs 4, 5 with 8 CPU burners on 4 CPUs); two consecutive full row-3 builds green (687 tests). `TtspProbe` left unchanged (green).

### SEC-M10-10 · M · §10 Containers and native memory: OOMKilled vs Java OOM, and Native Memory Tracking
- Status: `done` · Deps: SEC-M10-09 · needs: none
- Files touched: `modules/10-jvm-performance-and-troubleshooting.md` (region `SEC-M10-10`), lab `m10/s10/**`, `SOURCES.md`
- Inputs: [M10](modules/M10.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §10; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources; the JMH 1.37 `-sources.jar` from Maven Central for JMH claims; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JVMS, the tool man pages, the Troubleshooting Guide and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M10 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M10 §2 linked, not re-taught; every named test exists and passes (JIT-, timing- and benchmark-dependent tests green in 3 of 3 runs before they are kept, per M10 §1 "Nondeterminism"); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261214-0001-claudecode-cloud (main session). Lab `m10/s10`: 19 tests; targeted runs green 3 of 3 for every test (two of five runs with 6 CPU burners on 4 CPUs) and one full row-3 build (jvm 706). Framework vs language not needed and Security n/a (M10 §4).

### SEC-M10-11 · M · §11 A troubleshooting playbook: CPU spikes, slow leaks and peak-hour OOM
- Status: `done` · Deps: SEC-M10-10 · needs: none
- Files touched: `modules/10-jvm-performance-and-troubleshooting.md` (region `SEC-M10-11`), lab `m10/s11/**`, `SOURCES.md`
- Inputs: [M10](modules/M10.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §11; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources; the JMH 1.37 `-sources.jar` from Maven Central for JMH claims; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; openjdk.org and docs.oracle.com (with `curl`) for JEPs, the JVMS, the tool man pages, the Troubleshooting Guide and Javadoc.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only where M10 §4 skips it, with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M10 §2 linked, not re-taught; every named test exists and passes (JIT-, timing- and benchmark-dependent tests green in 3 of 3 runs before they are kept, per M10 §1 "Nondeterminism"); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261214-0601-claudecode-cloud (main session)

### QB-M10-01 · M · Q10.01–Q10.08
- Status: `done` · Deps: SEC-M10-01, -02, -03 · needs: none
- Files touched: `modules/10-jvm-performance-and-troubleshooting.md` (region `QB-M10-01`), lab `m10/outputs/**` (main `Q10_mm` classes and their tests in `Q10OutputsTest`), `SOURCES.md`
- Inputs: [M10](modules/M10.md) §5 rows Q10.01–Q10.08 and §3 (ledger rows and their Notes); STYLE-GUIDE §5, §7.3–7.5; [QUALITY-BAR](QUALITY-BAR.md) C, D; the sections each question drills.
- Acceptance: each question keeps the skeleton's anchor and heading, has a `<!-- ledger: … -->` line where M10 §5 lists rows (primary, secondary and duplicate IDs, and fixes the source errors in those rows' Notes), a prompt between the heading and `<details>`, and all five answer parts (QUALITY-BAR D1); every `Output` answer asserted by a test whose `@DisplayName` starts with its ID (invariants per M10 §1 "Nondeterminism"); Production scenario answers follow D9 and do not repeat a section callout; each answer answers its question and links its section for the mechanism (no re-teaching); every non-trivial snippet preceded by its approach and numbered steps; terms glossed or linked at first use; follow-ups answered; Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261214-1201-claudecode-cloud (main session)

### QB-M10-02 · M · Q10.09–Q10.15
- Status: `done` · Deps: SEC-M10-04, -05, -06 · needs: none
- Files touched: `modules/10-jvm-performance-and-troubleshooting.md` (region `QB-M10-02`), lab `m10/outputs/**` (main `Q10_mm` classes and their tests in `Q10OutputsTest`), `SOURCES.md`
- Inputs: [M10](modules/M10.md) §5 rows Q10.09–Q10.15 and §3 (ledger rows and their Notes); STYLE-GUIDE §5, §7.3–7.5; [QUALITY-BAR](QUALITY-BAR.md) C, D; the sections each question drills.
- Acceptance: each question keeps the skeleton's anchor and heading, has a `<!-- ledger: … -->` line where M10 §5 lists rows (primary, secondary and duplicate IDs, and fixes the source errors in those rows' Notes), a prompt between the heading and `<details>`, and all five answer parts (QUALITY-BAR D1); every `Output` answer asserted by a test whose `@DisplayName` starts with its ID (invariants per M10 §1 "Nondeterminism"); Production scenario answers follow D9 and do not repeat a section callout; each answer answers its question and links its section for the mechanism (no re-teaching); every non-trivial snippet preceded by its approach and numbered steps; terms glossed or linked at first use; follow-ups answered; Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261214-1801-claudecode-cloud (main session)

### QB-M10-03 · M · Q10.16–Q10.22
- Status: `done` · Deps: SEC-M10-07, -08, -11 · needs: none
- Files touched: `modules/10-jvm-performance-and-troubleshooting.md` (region `QB-M10-03`), lab `m10/outputs/**` (main `Q10_mm` classes and their tests in `Q10OutputsTest`), `SOURCES.md`
- Inputs: [M10](modules/M10.md) §5 rows Q10.16–Q10.22 and §3 (ledger rows and their Notes); STYLE-GUIDE §5, §7.3–7.5; [QUALITY-BAR](QUALITY-BAR.md) C, D; the sections each question drills.
- Acceptance: each question keeps the skeleton's anchor and heading, has a `<!-- ledger: … -->` line where M10 §5 lists rows (primary, secondary and duplicate IDs, and fixes the source errors in those rows' Notes), a prompt between the heading and `<details>`, and all five answer parts (QUALITY-BAR D1); every `Output` answer asserted by a test whose `@DisplayName` starts with its ID (invariants per M10 §1 "Nondeterminism"); Production scenario answers follow D9 and do not repeat a section callout; each answer answers its question and links its section for the mechanism (no re-teaching); every non-trivial snippet preceded by its approach and numbered steps; terms glossed or linked at first use; follow-ups answered; Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261215-0001-claudecode-cloud (main session)

### QB-M10-04 · M · Q10.23–Q10.30
- Status: `done` · Deps: SEC-M10-09, -10, -11 · needs: none
- Files touched: `modules/10-jvm-performance-and-troubleshooting.md` (region `QB-M10-04`), lab `m10/outputs/**` (main `Q10_mm` classes and their tests in `Q10OutputsTest`), `SOURCES.md`
- Inputs: [M10](modules/M10.md) §5 rows Q10.23–Q10.30 and §3 (ledger rows and their Notes); STYLE-GUIDE §5, §7.3–7.5; [QUALITY-BAR](QUALITY-BAR.md) C, D; the sections each question drills.
- Acceptance: each question keeps the skeleton's anchor and heading, has a `<!-- ledger: … -->` line where M10 §5 lists rows (primary, secondary and duplicate IDs, and fixes the source errors in those rows' Notes), a prompt between the heading and `<details>`, and all five answer parts (QUALITY-BAR D1); every `Output` answer asserted by a test whose `@DisplayName` starts with its ID (invariants per M10 §1 "Nondeterminism"); Production scenario answers follow D9 and do not repeat a section callout; each answer answers its question and links its section for the mechanism (no re-teaching); every non-trivial snippet preceded by its approach and numbered steps; terms glossed or linked at first use; follow-ups answered; Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261215-0601-claudecode-cloud (main session)

### EX-M10-01 · M · Ex10.1 · Benchmark it right
- Status: `done` · Deps: SEC-M10-04, -06 · needs: none
- Files touched: `modules/10-jvm-performance-and-troubleshooting.md` (region `EX-M10-01`), lab `m10/ex1/**` (main: starting code if any, and the solution; test: one test per criterion; benchmarks in test sources), `SOURCES.md`
- Inputs: [M10](modules/M10.md) §6 row Ex10.1; STYLE-GUIDE §7.1, §8.1; [QUALITY-BAR](QUALITY-BAR.md) E; the sections it uses.
- Acceptance: QUALITY-BAR E1 anatomy; every M10 §6 criterion has a test `@DisplayName("Ex10.1 · …")` and every such test maps to a criterion (E2); a criterion that depends on JIT, GC or benchmark timing keeps the fallback M10 §6 states if it is not green in 3 of 3 runs; the solution follows STYLE-GUIDE §7.1 (E4); Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261215-1201-claudecode-cloud (main session)

### EX-M10-02 · M · Ex10.2 · A thread-dump analyser
- Status: `done` · Deps: SEC-M10-05, -07, -11 · needs: none
- Files touched: `modules/10-jvm-performance-and-troubleshooting.md` (region `EX-M10-02`), lab `m10/ex2/**` (main: starting code if any, and the solution; test: one test per criterion; benchmarks in test sources), `SOURCES.md`
- Inputs: [M10](modules/M10.md) §6 row Ex10.2; STYLE-GUIDE §7.1, §8.1; [QUALITY-BAR](QUALITY-BAR.md) E; the sections it uses.
- Acceptance: QUALITY-BAR E1 anatomy; every M10 §6 criterion has a test `@DisplayName("Ex10.2 · …")` and every such test maps to a criterion (E2); a criterion that depends on JIT, GC or benchmark timing keeps the fallback M10 §6 states if it is not green in 3 of 3 runs; the solution follows STYLE-GUIDE §7.1 (E4); Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261215-1801-claudecode-cloud (main session)

### EX-M10-03 · M · Ex10.3 · Find and fix a slow leak
- Status: `done` · Deps: SEC-M10-05, -08, -09 · needs: none
- Files touched: `modules/10-jvm-performance-and-troubleshooting.md` (region `EX-M10-03`), lab `m10/ex3/**` (main: starting code if any, and the solution; test: one test per criterion; benchmarks in test sources), `SOURCES.md`
- Inputs: [M10](modules/M10.md) §6 row Ex10.3; STYLE-GUIDE §7.1, §8.1; [QUALITY-BAR](QUALITY-BAR.md) E; the sections it uses.
- Acceptance: QUALITY-BAR E1 anatomy; every M10 §6 criterion has a test `@DisplayName("Ex10.3 · …")` and every such test maps to a criterion (E2); a criterion that depends on JIT, GC or benchmark timing keeps the fallback M10 §6 states if it is not green in 3 of 3 runs; the solution follows STYLE-GUIDE §7.1 (E4); Standard checks rows 3, 4, 5, 6 for `jvm`.
- Done by: S20261216-0001-claudecode-cloud (main session)

### CLOSE-M10 · M
- Status: `done` · Deps: every SEC, QB and EX task of M10 · needs: none
- Files touched: `modules/10-jvm-performance-and-troubleshooting.md` (the three `CLOSE-M10` regions: Summary, Check your understanding, Connections), `PROGRESS.md` (row 10), `_meta/sources/*.md` (status `written` for the 20 primary rows listed in M10 §3), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: the whole module; [M10](modules/M10.md) §2, §3; STYLE-GUIDE §2.3, §9; [QUALITY-BAR](QUALITY-BAR.md) (all items).
- Acceptance: QUALITY-BAR F1–F4 and every other item checked with its command, one line per item in the LOG; `grep -c 'TASK:' modules/10-jvm-performance-and-troubleshooting.md` prints 0; every ledger row of M10 §3 whose primary target is 10 is `written` with its question or section (secondary rows untouched); every incoming promise listed in M10 §2 lands on a section or question of 10 that answers it, or a HOUSE task is queued to narrow or fix those links (as HOUSE-14 and HOUSE-16 did for 08 and 09); the SOURCES.md 10 block holds every URL of the module; Standard checks row 8 (full build, `-DexcludedGroups=docker` if Docker is absent) plus rows 4, 5, 6; module-stats row 10 has no flag.
- Done by: S20261216-0601-claudecode-cloud (main session)

### HOUSE-26 · S · Incoming links to 10 from 01, 02, 04, 05, 06 narrowed to their sections (found by CLOSE-M10)
- Status: `done` · Deps: CLOSE-M10 · needs: none
- Files touched: `modules/01-java-oop-fundamentals.md`, `modules/02-java-equality-immutability-records.md`, `modules/04-java-collections-internals.md`, `modules/05-java-lambdas-streams-optional.md`, `modules/06-java-exceptions-strings-io.md` (link targets and link text only, at the sentences listed below, plus the one removal in 06 l.492), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: [M10](modules/M10.md) §2 "Incoming promises"; the 10 section headings; the sentences below (line numbers as of 2026-12-16; find each by its quoted words if they moved).
- Finding: every in-text link into 10 targets the module file without an anchor. CLOSE-M10 checked each promise against the module. Section anchors (module `10-jvm-performance-and-troubleshooting.md`): §1 `#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation`, §2 `#2-what-the-jit-does-inlining-devirtualization-intrinsics-and-deoptimization`, §3 `#3-warm-up-and-start-up-class-data-sharing-and-the-ahead-of-time-cache`, §4 `#4-microbenchmarking-with-jmh-and-why-naive-timing-lies`, §5 `#5-the-diagnostic-command-line-tools-jcmd-jstack-jmap-jstat-and-jinfo`, §6 `#6-profiling-with-jdk-flight-recorder-and-mission-control`, §7 `#7-thread-dumps-states-deadlocks-and-contention`, §8 `#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size`, §9 `#9-outofmemoryerror-kinds-and-what-each-one-means`, §10 `#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking`.
  - → §1: 01 l.53 ("the JIT to [10]"); 01 l.145 ("Hot methods are JIT-compiled"); 05 l.2084 ("its effect depends on the JIT").
  - → §2: 01 l.863 ("How the JIT removes the lookup (inlining, devirtualization)"); 01 l.922 ("how the JIT removes it"); 01 l.2482 ("Is a virtual call slow?"); 06 l.483 (C2 and `OmitStackTraceInFastThrow`, answered by Q10.04 in §2's drill list).
  - → §3: 05 l.302 ("Measuring and reducing startup cost").
  - → §4: 02 l.709 and l.808 ("Measure before trading immutability away"); 05 l.2239 ("benchmarking is [10]").
  - → §5: 02 l.144 ("a heap histogram … showing far more instances").
  - → §6: 01 l.1538 ("profiling in [10]"); 01 l.2730 ("boxing in hot loops allocates"); 02 l.1699 ("without a profile showing `hashCode`"); 05 l.861 ("an allocation profiler"); 05 l.2073 ("a profiler question"); 06 l.546 (`fillInStackTrace` in a profiler); 06 l.1139 (a custom JFR configuration for `jdk.Deserialization`; §6 teaches the settings files and per-event overrides); 06 l.1823 ("CPU time in `fillInStackTrace`").
  - → §7: 05 l.550 ("diagnosis is [10]", after `Thread.print`); 05 l.1097 ("To spot saturation, take a thread dump"); 05 l.2260 (`Thread.print`); 06 l.689 ("A thread dump of the stuck process"); 06 l.1940 ("Take a thread dump of the running instance").
  - → §8: 04 l.1465 ("Measuring and heap dumps are [10]"); 05 l.304 ("covers reading" the heap-dump path through a `$$Lambda` field); 06 l.549 (the heap dump on `OutOfMemoryError`); 06 l.812 ("a heap histogram or dump in which `String` and `byte[]` dominate").
  - → §9: 06 l.493 (`OutOfMemoryError` table row); 06 l.503 ("Diagnosis, heap dumps and sizing are [10]").
  - → §10: 06 l.989 (mapped buffers outside the heap); 06 l.2571 ("lives outside the heap until the buffer is collected").
  - Unanswered promise: 06 l.492 (`StackOverflowError` table row, "[02], [10]"): 10 does not diagnose stack overflows (only §9's JVMS paragraph names the error), so remove the `, [10](…)` link and keep `[02]`.
  - Unchanged (module-level by design): 01 Connections l.3061, 02 Connections l.2712, 04 Connections l.3464, 06 Connections l.3180.
- Acceptance: each listed link targets its section anchor (link text `10 § N`, as HOUSE-16 did); 06 l.492 keeps only `[02]`; nothing else in those sentences changes; `grep -c '10-jvm-performance-and-troubleshooting.md)' modules/0[1-6]*.md` counts only the four unchanged links; Standard checks rows 5 and 6.
- Done by: S20261216-1201-claudecode-cloud, claude-opus-5-5 (main session)

### HOUSE-27 · S · Incoming links to 10 from 08 and 09 narrowed to their sections, two unanswered promises reworded (found by CLOSE-M10)
- Status: `done` · Deps: CLOSE-M10 · needs: none
- Files touched: `modules/08-jvm-memory-and-class-loading.md`, `modules/09-jvm-garbage-collection.md` (link targets and link text only, at the sentences listed below, plus the two rewordings), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: as HOUSE-26 (same section anchors); line numbers as of 2026-12-16.
  - → §1: 08 l.66 ("The JIT (just-in-time) compilers"); 08 l.80 (code cache row, "diagnosed in [10]"); 08 l.909 ("what the JIT compiler turns it into"); 08 l.2642 ("the compilers are [10]"); 09 l.61 ("the JIT (just-in-time) compiler"); 09 l.1745 ("C2 (the optimizing JIT compiler").
  - → §2: 08 l.403 ("Inlining decisions (method size, call-site profile, megamorphic calls)"); 08 l.406 ("When and why code deoptimizes"); 08 l.1966 ("the inlining decisions").
  - → §3: 08 l.562 ("Start-up tuning with them"); 08 l.652 ("reduced with CDS and the AOT cache"); 08 l.659 (JEP 483); 08 l.1105 ("Start-up cost and the ahead-of-time cache").
  - → §4: 08 l.472, l.1972 ("JMH, [10]"); 08 l.1119, l.1126, l.1127, l.2720 ("a measurement question for [10]"); 08 l.1311 ("measure with a profiler and JMH"); 08 l.1331, l.1369, l.3924 ("a measurement"); 08 l.1526 ("only a benchmark"); 08 l.2796, l.2851, l.2995 (JMH).
  - → §5: 09 l.183 (`jcmd <pid> VM.flags`); 09 l.933, l.1523 (`jcmd` on the heap of a running JVM); 09 l.3567 ("MXBeans for the live metrics").
  - → §6: 08 l.473 ("JFR allocation profiling"); 08 l.1313 ("profiling itself is [10]"); 08 l.1916, l.2846 ("recording and reading them"); 09 l.181, l.1777 ("recording and reading"); 09 l.629 ("Measuring before and after a switch"); 09 l.1885 ("a CPU profile of that thread"); 09 l.1897, l.3153 ("sample with JFR instead"); 09 l.2518 ("covers the recording"); 09 l.2999, l.3098 (JFR allocation profile); 09 l.3031 ("a recording started during an incident"); 09 l.3227 ("a CPU profile of that thread").
  - → §7: 09 l.1390 ("the `Finalizer` thread's stack in a thread dump").
  - → §8: 08 l.62 ("reading the chain from a root to a leaked object in a heap dump"); 08 l.170 (heap-dump access control; §8 has the **Security:** item); 08 l.315 ("measuring live sets and heap dumps"); 08 l.829 ("the path from a GC root to the old loader"); 08 l.1717 ("The heap-side diagnosis"); 08 l.2450 ("Heap-dump analysis itself"); 08 l.3618 ("reading heap dumps"); 09 l.179, l.1966 ("the path from a root to the leaked objects"); 09 l.1968 ("a heap dump taken on the way"); 09 l.2911 ("The heap-dump workflow").
  - → §9: 08 l.83 (direct-buffer and thread errors "diagnosed in [10]"); 08 l.1494 ("diagnosis is [10]", direct buffers); 08 l.1895 ("in the end an `OutOfMemoryError`").
  - → §10: 08 l.70, l.1495, l.3070 (Native Memory Tracking and RSS); 08 l.146, l.164, l.1716 (sizing against the container from measured memory); 08 l.1502 ("the kernel's OOM killer"); 08 l.1705 ("a resident size well above NMT's committed total"); 08 l.1707 ("the baseline-and-diff workflow"); 08 l.2471 ("the container's memory limit stops the process"); 09 l.1486, l.1667, l.1677, l.2934 (Native Memory Tracking on the real service); 09 l.1657 ("[10] separates it from" a Java OOM).
  - Unanswered promise 1: 08 l.1163 ("How the JIT folds constants and inlines through a handle is [10]"): 10 does not teach constant folding through `static final` method handles. Reword to promise only what §2 teaches ("How the JIT inlines is [10 § 2]") or remove the sentence's link; do not add a new claim.
  - Unanswered promise 2: 09 l.1759 ("Why the JIT compiles some loops as counted loops and what strip mining costs in throughput is [10]"): 10 §2 covers counted loops (unrolling, range-check elimination) but not loop strip mining's throughput cost. Reword to promise only the counted-loop optimizations, linked to 10 § 2.
  - Unchanged (module-level by design): 08 header `Leads to` l.5, 08 Connections l.4009, 09 header `Leads to` l.5, 09 Connections `Read next` l.4110.
- Acceptance: each listed link targets its section anchor (link text `10 § N`); the two rewordings add no new fact; `grep -c '10-jvm-performance-and-troubleshooting.md)' modules/0[89]*.md` counts only the four unchanged links; Standard checks rows 5 and 6.
- Done by: S20261216-1201-claudecode-cloud, claude-opus-5-5 (main session)

### REVIEW-M10 · L
- Status: `done` · Deps: CLOSE-M10 · needs: none
- Files touched: `_meta/reviews/REVIEW-M10.md`, `_meta/TASKS.md` (FIX tasks), `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: RUN.md §4 (independent review); the module file; [M10](modules/M10.md); STYLE-GUIDE; [QUALITY-BAR](QUALITY-BAR.md).
- Acceptance: run in a session different from every `Done by` session of M10's tasks, or by a fresh read-only subagent given only the module path, QUALITY-BAR, STYLE-GUIDE and M10; every finding has a severity, location and fix, and becomes a FIX task or a recorded rejection.
- Done by: S20261216-1201-claudecode-cloud (a fresh read-only general-purpose subagent on sonnet, in a session other than every M10 module-task `Done by`; the main session transcribed its verdict into [REVIEW-M10](reviews/REVIEW-M10.md): CHANGES_REQUIRED, 0 BLOCKER · 0 MAJOR · 4 MINOR · 5 NIT → FIX-M10-01..04; no rejection)

### FIX-M10-01 · S · Q10.29 code block is an unmarked snippet that carries behavior (REVIEW-M10 finding 1)
- Status: `done` · Deps: REVIEW-M10 · needs: none
- Files touched: `modules/10-jvm-performance-and-troubleshooting.md` (Q10.29 Code only), `_meta/reviews/REVIEW-M10.md` (Resolutions), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`; if the lab route is taken, the new lab files under `labs/jvm/src/{main,test}/java/dev/interview/jvm/m10/`
- Inputs: REVIEW-M10 finding 1; STYLE-GUIDE §7.3 (snippet kinds); Q10.29 (about l.4200–4240); `HotThreadsTest` (busy-loop pattern, read-only).
- Acceptance: the block either is an Excerpt of a lab file whose test asserts the claimed behavior (the spinning loop uses CPU while the queue is empty; the fixed loop parks), or starts with `// Partial: …` and the surrounding text claims no behavior for it; the reviewer's snippet rule holds (every java block is an Excerpt, a Complete, or a marked Partial); Standard checks rows 3 (`jvm`, if Java changed), 4, 5 and 6.
- Done by: S20261216-1201-claudecode-cloud, claude-opus-5-5 (main session)

### FIX-M10-02 · S · Status markers at first mention, Java 28 outside Version notes, RSS/NMT glosses (REVIEW-M10 findings 2, 4, 7)
- Status: `done` · Deps: REVIEW-M10 · needs: none
- Files touched: `modules/10-jvm-performance-and-troubleshooting.md` (the lines named in the findings only), `_meta/reviews/REVIEW-M10.md` (Resolutions), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: REVIEW-M10 findings 2, 4, 7; STYLE-GUIDE §4.2 (status markers, later-release content); M10 decision 22; the §3 and §6 Version notes (l.731, l.1531) for the marker wording already verified there.
- Acceptance: `jdk.CPUTimeSample`, `jdk.MethodTiming`/`jdk.MethodTrace`, JEP 518 sampling, the AOT cache / `-XX:AOTCacheOutput` / JEP 515 profiles carry their status marker at first mention (marker text copied from the existing verified markers, no new claim); `grep -n 'JEP 544'` hits only Version notes; "RSS" and "NMT" are expanded at first use in §10 (diagram or first sentence); Standard checks rows 5 and 6.
- Done by: S20261216-1201-claudecode-cloud, claude-opus-5-5 (main session)

### FIX-M10-03 · S · Internal bookkeeping (ledger IDs, SYLLABUS decision) in reader-facing prose (REVIEW-M10 finding 3)
- Status: `done` · Deps: REVIEW-M10 · needs: none
- Files touched: `modules/10-jvm-performance-and-troubleshooting.md`, `_meta/reviews/REVIEW-M10.md` (Resolutions), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: REVIEW-M10 finding 3.
- Acceptance: `grep -v '<!-- ledger' modules/10-jvm-performance-and-troubleshooting.md | grep -cE '(architect-md|core-java-240|core-java-pdf|data-storage-md|honeywell-optum-md|security-jpa-md|microservices-pdf|spring-pdf|spring-data-jpa-pdf|system-design-pdf|architect-answers-pdf)-[0-9]'` → 0 and no "SYLLABUS decision" in prose; each `<!-- ledger -->` line unchanged; the sentences still read correctly after removal; Standard checks rows 5 and 6.
- Done by: S20261216-1201-claudecode-cloud, claude-opus-5-5 (main session)

### FIX-M10-04 · S · §10 Security item, §6 Framework vs language callout, JMH stub tag, `PoolOomProbe` bound (REVIEW-M10 findings 5, 6, 8, 9)
- Status: `done` · Deps: REVIEW-M10 · needs: none
- Files touched: `modules/10-jvm-performance-and-troubleshooting.md`, `SOURCES.md` (3 URLs under 10), `labs/jvm/src/test/java/dev/interview/jvm/m10/s09/PoolOomProbe.java` (comment or bounded wait only), `_meta/reviews/REVIEW-M10.md` (Resolutions), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: REVIEW-M10 findings 5, 6, 8, 9; STYLE-GUIDE §3 (Security item), §6 (Framework vs language); the l.801 claim and the JMH 1.37 generated source (`labs/jvm/target/generated-sources/annotations/…DeadCodeBenchmark_returned_jmhTest.java` after a build, or JMH 1.37 `BenchmarkGenerator`).
- Acceptance: §10 has a `**Security:**` item or a "no security dimension" sentence, with a basis tag; §6 has a short Framework vs language callout (JFR is the JVM's; Micrometer and OpenTelemetry are libraries), each claim tagged; the l.801 claim is verified against the generated source and its tag cites it, or the claim is removed; `PoolOomProbe` explains or bounds its 200 ms wait; Standard checks rows 3 (`jvm`, if Java changed), 4, 5 and 6.
- Done by: S20261216-1201-claudecode-cloud, claude-opus-5-5 (main session)

### PLAN-M11 · M
- Status: `done` · Deps: G1 (ticked), REVIEW-M10 fixes done · needs: none
- Files touched: `_meta/modules/M11.md`, `modules/11-concurrency-threads-and-jmm.md` (skeleton with `<!-- TASK: <ID> -->` regions, STYLE-GUIDE §2.4), `labs/concurrency/**` (new Maven module: `pom.xml`, smoke test, support copies), `labs/pom.xml` (`<modules>`), `_meta/TASKS.md` (append SEC, QB, EX, CLOSE, REVIEW tasks), `_meta/STATE.md`, `_meta/LOG.md`, `PROGRESS.md` (row 11 `writing`)
- Inputs: RUN.md §9; SYLLABUS §1 row 11, §4 module 11 checklist (and the 01, 08, 10, 12, 13, 14 checklists for boundaries); STYLE-GUIDE; [QUALITY-BAR](QUALITY-BAR.md); ledger rows targeting 11; the `### Q` headings of modules 01 to 10 and 17; [M10](modules/M10.md) as the shape reference; every planned link into 11 from the existing modules.
- Acceptance: the RUN.md §9 outputs 1 to 4; breadth gate (every SYLLABUS 11 checkbox and every ledger row targeting 11 has a section, a question or a recorded reason); the skeleton has every heading and anchor; Standard checks rows 3 (no Docker needed), 4, 5, 6 pass for `concurrency`; SEC, QB, EX, CLOSE, REVIEW tasks appended with inputs, files, `needs:` and acceptance.
- Done by: S20261216-1801-claudecode-cloud (main session; smoke test and helper copies written together, green on the first run, then 3 of 3)

Appended by PLAN-M11 (S20261216-1801-claudecode-cloud). Plan: [M11](modules/M11.md). Shared rules for every task below: write only inside the task's own `<!-- TASK: <ID> -->` region(s) of `modules/11-concurrency-threads-and-jmm.md`, in one edit at the end; lab paths are under `labs/concurrency/src/{main,test}/java/dev/interview/concurrency/m11/` (main and test mirror each other); `dev.interview.concurrency.support.*` (`ChildJvm`, `OutputCapture`, `InMemoryCompiler`) are read-only copies (SYLLABUS §9 decision 23), and `m11.support.ThreadStates` is created only by SEC-M11-03 and read-only afterwards; threads in tests are coordinated with latches, barriers or `join`, never `Thread.sleep` for ordering, and every started thread is ended (M11 §1 "Nondeterminism"); racy programs are asserted only against their permitted set and what the JMM permits is claimed from the JLS only (STYLE-GUIDE §7.5, M11 §1 routes R4 and R5; no jcstress); invariant tests are kept only if green in 3 of 3 full runs; HotSpot-specific statements say "in HotSpot"; `SOURCES.md` under an "11 concurrency-threads-and-jmm" heading for every new URL; `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md` for bookkeeping. No task needs Docker or vision. The lab has no dependency beyond `spring-boot-starter-test` (PLAN-M11). No length target (SYLLABUS §9 decision 21). Every task that writes Java follows the java-workflow skill where the harness has it; otherwise tests first in the main session.

### SEC-M11-01 · M · §1 Processes and threads, concurrency vs parallelism, and Amdahl's Law
- Status: `done` · Deps: none · needs: none
- Files touched: `modules/11-concurrency-threads-and-jmm.md` (region `SEC-M11-01`), lab `m11/s01/**`, `VERSIONS.md` (only to append a row to "Java concurrency JEPs" for a JEP this section cites that is not there yet), `SOURCES.md`
- Inputs: [M11](modules/M11.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §1; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; docs.oracle.com and openjdk.org (with `curl`) for the JLS 25, the JVMS 25, the Java 25 Javadoc, JEPs and release notes.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M11 §2 linked, not re-taught; every named test exists and passes (invariant tests green in 3 of 3 runs before they are kept; no test asserts that a race or reordering happens); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261216-1801-claudecode-cloud (main session; tests first, then `Speedup` and `SharedAndPrivate`; 3 of 3 runs green)

### SEC-M11-02 · M · §2 Creating and starting threads: `Thread`, `Runnable`, `Callable`, daemons and priorities
- Status: `done` · Deps: SEC-M11-01 · needs: none
- Files touched: `modules/11-concurrency-threads-and-jmm.md` (region `SEC-M11-02`), lab `m11/s02/**`, `VERSIONS.md` (only to append a row to "Java concurrency JEPs" for a JEP this section cites that is not there yet), `SOURCES.md`
- Inputs: [M11](modules/M11.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §2; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; docs.oracle.com and openjdk.org (with `curl`) for the JLS 25, the JVMS 25, the Java 25 Javadoc, JEPs and release notes.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M11 §2 linked, not re-taught; every named test exists and passes (invariant tests green in 3 of 3 runs before they are kept; no test asserts that a race or reordering happens); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261217-0001-claudecode-cloud (main session, tests first in the main session; no java-workflow skill in this harness)

### SEC-M11-03 · M · §3 Thread states and scheduling: `sleep`, `join` and `yield`
- Status: `done` · Deps: SEC-M11-02 · needs: none
- Files touched: `modules/11-concurrency-threads-and-jmm.md` (region `SEC-M11-03`), lab `m11/s03/**`, `m11/support/ThreadStates.java` (test; created here, read-only afterwards), `VERSIONS.md` (only to append a row to "Java concurrency JEPs" for a JEP this section cites that is not there yet), `SOURCES.md`
- Inputs: [M11](modules/M11.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §3; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; docs.oracle.com and openjdk.org (with `curl`) for the JLS 25, the JVMS 25, the Java 25 Javadoc, JEPs and release notes.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M11 §2 linked, not re-taught; every named test exists and passes (invariant tests green in 3 of 3 runs before they are kept; no test asserts that a race or reordering happens); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261217-0601-claudecode-cloud (main session)

### SEC-M11-04 · M · §4 Interruption: cooperative cancellation and `InterruptedException`
- Status: `done` · Deps: SEC-M11-03 · needs: none
- Files touched: `modules/11-concurrency-threads-and-jmm.md` (region `SEC-M11-04`), lab `m11/s04/**`, `VERSIONS.md` (only to append a row to "Java concurrency JEPs" for a JEP this section cites that is not there yet), `SOURCES.md`
- Inputs: [M11](modules/M11.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §4; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; docs.oracle.com and openjdk.org (with `curl`) for the JLS 25, the JVMS 25, the Java 25 Javadoc, JEPs and release notes.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M11 §2 linked, not re-taught; every named test exists and passes (invariant tests green in 3 of 3 runs before they are kept; no test asserts that a race or reordering happens); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261217-1201-claudecode-cloud (main session)

### SEC-M11-05 · M · §5 Race conditions and atomicity: check-then-act and read-modify-write
- Status: `done` · Deps: SEC-M11-04 · needs: none
- Files touched: `modules/11-concurrency-threads-and-jmm.md` (region `SEC-M11-05`), lab `m11/s05/**`, `VERSIONS.md` (only to append a row to "Java concurrency JEPs" for a JEP this section cites that is not there yet), `SOURCES.md`
- Inputs: [M11](modules/M11.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §5; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; docs.oracle.com and openjdk.org (with `curl`) for the JLS 25, the JVMS 25, the Java 25 Javadoc, JEPs and release notes.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M11 §2 linked, not re-taught; every named test exists and passes (invariant tests green in 3 of 3 runs before they are kept; no test asserts that a race or reordering happens); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261217-1801-claudecode-cloud (main session)

### SEC-M11-06 · M · §6 `synchronized`: monitors, intrinsic locks and reentrancy
- Status: `done` · Deps: SEC-M11-05 · needs: none
- Files touched: `modules/11-concurrency-threads-and-jmm.md` (region `SEC-M11-06`), lab `m11/s06/**`, `VERSIONS.md` (only to append a row to "Java concurrency JEPs" for a JEP this section cites that is not there yet), `SOURCES.md`
- Inputs: [M11](modules/M11.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §6; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; docs.oracle.com and openjdk.org (with `curl`) for the JLS 25, the JVMS 25, the Java 25 Javadoc, JEPs and release notes.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M11 §2 linked, not re-taught; every named test exists and passes (invariant tests green in 3 of 3 runs before they are kept; no test asserts that a race or reordering happens); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261218-0001-claudecode-cloud (main session)

### SEC-M11-07 · M · §7 `wait`, `notify` and `notifyAll`: guarded blocks and spurious wake-ups
- Status: `done` · Deps: SEC-M11-06 · needs: none
- Files touched: `modules/11-concurrency-threads-and-jmm.md` (region `SEC-M11-07`), lab `m11/s07/**`, `VERSIONS.md` (only to append a row to "Java concurrency JEPs" for a JEP this section cites that is not there yet), `SOURCES.md`
- Inputs: [M11](modules/M11.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §7; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; docs.oracle.com and openjdk.org (with `curl`) for the JLS 25, the JVMS 25, the Java 25 Javadoc, JEPs and release notes.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M11 §2 linked, not re-taught; every named test exists and passes (invariant tests green in 3 of 3 runs before they are kept; no test asserts that a race or reordering happens); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261218-0601-claudecode-cloud (main session)

### SEC-M11-08 · L · §8 The Java Memory Model: visibility, reordering and happens-before
- Status: `done` · Deps: SEC-M11-07 · needs: none
- Files touched: `modules/11-concurrency-threads-and-jmm.md` (region `SEC-M11-08`), lab `m11/s08/**`, `VERSIONS.md` (only to append a row to "Java concurrency JEPs" for a JEP this section cites that is not there yet), `SOURCES.md`
- Inputs: [M11](modules/M11.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §8; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; docs.oracle.com and openjdk.org (with `curl`) for the JLS 25, the JVMS 25, the Java 25 Javadoc, JEPs and release notes.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M11 §2 linked, not re-taught; every named test exists and passes (invariant tests green in 3 of 3 runs before they are kept; no test asserts that a race or reordering happens); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261218-1201-claudecode-cloud (main session)

### SEC-M11-09 · M · §9 `volatile`: visibility and ordering without atomicity
- Status: `done` · Deps: SEC-M11-08 · needs: none
- Files touched: `modules/11-concurrency-threads-and-jmm.md` (region `SEC-M11-09`), lab `m11/s09/**`, `VERSIONS.md` (only to append a row to "Java concurrency JEPs" for a JEP this section cites that is not there yet), `SOURCES.md`
- Inputs: [M11](modules/M11.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §9; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; docs.oracle.com and openjdk.org (with `curl`) for the JLS 25, the JVMS 25, the Java 25 Javadoc, JEPs and release notes.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M11 §2 linked, not re-taught; every named test exists and passes (invariant tests green in 3 of 3 runs before they are kept; no test asserts that a race or reordering happens); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261218-1801-claudecode-cloud (main session)

### SEC-M11-10 · M · §10 Safe publication, `final` fields and double-checked locking
- Status: `done` · Deps: SEC-M11-09 · needs: none
- Files touched: `modules/11-concurrency-threads-and-jmm.md` (region `SEC-M11-10`), lab `m11/s10/**`, `VERSIONS.md` (only to append a row to "Java concurrency JEPs" for a JEP this section cites that is not there yet), `SOURCES.md`
- Inputs: [M11](modules/M11.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §10; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; docs.oracle.com and openjdk.org (with `curl`) for the JLS 25, the JVMS 25, the Java 25 Javadoc, JEPs and release notes.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M11 §2 linked, not re-taught; every named test exists and passes (invariant tests green in 3 of 3 runs before they are kept; no test asserts that a race or reordering happens); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261219-0001-claudecode-cloud (main session)

### SEC-M11-11 · M · §11 `ThreadLocal`: per-thread state, leaks in pools and `InheritableThreadLocal`
- Status: `done` · Deps: SEC-M11-10 · needs: none
- Files touched: `modules/11-concurrency-threads-and-jmm.md` (region `SEC-M11-11`), lab `m11/s11/**`, `VERSIONS.md` (only to append a row to "Java concurrency JEPs" for a JEP this section cites that is not there yet), `SOURCES.md`
- Inputs: [M11](modules/M11.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §11; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; docs.oracle.com and openjdk.org (with `curl`) for the JLS 25, the JVMS 25, the Java 25 Javadoc, JEPs and release notes.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M11 §2 linked, not re-taught; every named test exists and passes (invariant tests green in 3 of 3 runs before they are kept; no test asserts that a race or reordering happens); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261219-0601-claudecode-cloud (main session)

### SEC-M11-12 · M · §12 Thread-safety strategies: confinement, immutability and synchronization
- Status: `done` · Deps: SEC-M11-11 · needs: none
- Files touched: `modules/11-concurrency-threads-and-jmm.md` (region `SEC-M11-12`), lab `m11/s12/**`, `VERSIONS.md` (only to append a row to "Java concurrency JEPs" for a JEP this section cites that is not there yet), `SOURCES.md`
- Inputs: [M11](modules/M11.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §12; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; docs.oracle.com and openjdk.org (with `curl`) for the JLS 25, the JVMS 25, the Java 25 Javadoc, JEPs and release notes.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M11 §2 linked, not re-taught; every named test exists and passes (invariant tests green in 3 of 3 runs before they are kept; no test asserts that a race or reordering happens); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261219-1201-claudecode-cloud (main session)

### QB-M11-01 · M · Q11.01–Q11.08
- Status: `done` · Deps: SEC-M11-01, -02, -03, -07 · needs: none
- Files touched: `modules/11-concurrency-threads-and-jmm.md` (region `QB-M11-01`), lab `m11/outputs/**` (main `Q11_mm` classes and their tests in `Q11OutputsTest`), `SOURCES.md`
- Inputs: [M11](modules/M11.md) §5 rows Q11.01–Q11.08 and §3 (ledger rows and their Notes); STYLE-GUIDE §5, §7.3–7.5; [QUALITY-BAR](QUALITY-BAR.md) C, D; the sections each question drills.
- Acceptance: each question keeps the skeleton's anchor and heading, has a `<!-- ledger: … -->` line where M11 §5 lists rows (primary, secondary and duplicate IDs, and fixes the source errors in those rows' Notes), a prompt between the heading and `<details>`, and all five answer parts (QUALITY-BAR D1); every `Output` answer asserted by a test whose `@DisplayName` starts with its ID (the permitted set for racy code, M11 §1 R4 and R5); Production scenario answers follow D9 and do not repeat a section callout; each answer answers its question and links its section for the mechanism (no re-teaching); every non-trivial snippet preceded by its approach and numbered steps; terms glossed or linked at first use; follow-ups answered; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261219-1801-claudecode-cloud (main session)

### QB-M11-02 · M · Q11.09–Q11.16
- Status: `done` · Deps: SEC-M11-04, -05, -06 · needs: none
- Files touched: `modules/11-concurrency-threads-and-jmm.md` (region `QB-M11-02`), lab `m11/outputs/**` (main `Q11_mm` classes and their tests in `Q11OutputsTest`), `SOURCES.md`
- Inputs: [M11](modules/M11.md) §5 rows Q11.09–Q11.16 and §3 (ledger rows and their Notes); STYLE-GUIDE §5, §7.3–7.5; [QUALITY-BAR](QUALITY-BAR.md) C, D; the sections each question drills.
- Acceptance: each question keeps the skeleton's anchor and heading, has a `<!-- ledger: … -->` line where M11 §5 lists rows (primary, secondary and duplicate IDs, and fixes the source errors in those rows' Notes), a prompt between the heading and `<details>`, and all five answer parts (QUALITY-BAR D1); every `Output` answer asserted by a test whose `@DisplayName` starts with its ID (the permitted set for racy code, M11 §1 R4 and R5); Production scenario answers follow D9 and do not repeat a section callout; each answer answers its question and links its section for the mechanism (no re-teaching); every non-trivial snippet preceded by its approach and numbered steps; terms glossed or linked at first use; follow-ups answered; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261220-0001-claudecode-cloud (main session)

### QB-M11-03 · M · Q11.17–Q11.24
- Status: `done` · Deps: SEC-M11-07, -08, -09, -10 · needs: none
- Files touched: `modules/11-concurrency-threads-and-jmm.md` (region `QB-M11-03`), lab `m11/outputs/**` (main `Q11_mm` classes and their tests in `Q11OutputsTest`), `SOURCES.md`
- Inputs: [M11](modules/M11.md) §5 rows Q11.17–Q11.24 and §3 (ledger rows and their Notes); STYLE-GUIDE §5, §7.3–7.5; [QUALITY-BAR](QUALITY-BAR.md) C, D; the sections each question drills.
- Acceptance: each question keeps the skeleton's anchor and heading, has a `<!-- ledger: … -->` line where M11 §5 lists rows (primary, secondary and duplicate IDs, and fixes the source errors in those rows' Notes), a prompt between the heading and `<details>`, and all five answer parts (QUALITY-BAR D1); every `Output` answer asserted by a test whose `@DisplayName` starts with its ID (the permitted set for racy code, M11 §1 R4 and R5); Production scenario answers follow D9 and do not repeat a section callout; each answer answers its question and links its section for the mechanism (no re-teaching); every non-trivial snippet preceded by its approach and numbered steps; terms glossed or linked at first use; follow-ups answered; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261220-0601-claudecode-cloud (main session)

### QB-M11-04 · M · Q11.25–Q11.30
- Status: `done` · Deps: SEC-M11-10, -11, -12 · needs: none
- Files touched: `modules/11-concurrency-threads-and-jmm.md` (region `QB-M11-04`), lab `m11/outputs/**` (main `Q11_mm` classes and their tests in `Q11OutputsTest`), `SOURCES.md`
- Inputs: [M11](modules/M11.md) §5 rows Q11.25–Q11.30 and §3 (ledger rows and their Notes); STYLE-GUIDE §5, §7.3–7.5; [QUALITY-BAR](QUALITY-BAR.md) C, D; the sections each question drills.
- Acceptance: each question keeps the skeleton's anchor and heading, has a `<!-- ledger: … -->` line where M11 §5 lists rows (primary, secondary and duplicate IDs, and fixes the source errors in those rows' Notes), a prompt between the heading and `<details>`, and all five answer parts (QUALITY-BAR D1); every `Output` answer asserted by a test whose `@DisplayName` starts with its ID (the permitted set for racy code, M11 §1 R4 and R5); Production scenario answers follow D9 and do not repeat a section callout; each answer answers its question and links its section for the mechanism (no re-teaching); every non-trivial snippet preceded by its approach and numbered steps; terms glossed or linked at first use; follow-ups answered; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261220-1201-claudecode-cloud (main session)

### EX-M11-01 · M · Ex11.1 · A cancellable worker
- Status: `done` · Deps: SEC-M11-02, -03, -04 · needs: none
- Files touched: `modules/11-concurrency-threads-and-jmm.md` (region `EX-M11-01`), lab `m11/ex1/**` (main: starting code if any, and the solution; test: one test per criterion), `SOURCES.md`
- Inputs: [M11](modules/M11.md) §6 row Ex11.1; STYLE-GUIDE §7.1, §7.5, §8.1; [QUALITY-BAR](QUALITY-BAR.md) E; the sections it uses.
- Acceptance: QUALITY-BAR E1 anatomy; every M11 §6 criterion has a test `@DisplayName("Ex11.1 · …")` and every such test maps to a criterion (E2); concurrency criteria asserted as invariants over repeated runs (green 3 of 3) or bounded waits, never as one interleaving; the solution follows STYLE-GUIDE §7.1 (E4); Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261220-1801-claudecode-cloud (main session)

### EX-M11-02 · M · Ex11.2 · A bounded buffer with `wait` and `notifyAll`
- Status: `done` · Deps: SEC-M11-06, -07 · needs: none
- Files touched: `modules/11-concurrency-threads-and-jmm.md` (region `EX-M11-02`), lab `m11/ex2/**` (main: starting code if any, and the solution; test: one test per criterion), `SOURCES.md`
- Inputs: [M11](modules/M11.md) §6 row Ex11.2; STYLE-GUIDE §7.1, §7.5, §8.1; [QUALITY-BAR](QUALITY-BAR.md) E; the sections it uses.
- Acceptance: QUALITY-BAR E1 anatomy; every M11 §6 criterion has a test `@DisplayName("Ex11.2 · …")` and every such test maps to a criterion (E2); concurrency criteria asserted as invariants over repeated runs (green 3 of 3) or bounded waits, never as one interleaving; the solution follows STYLE-GUIDE §7.1 (E4); Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261221-0001-claudecode-cloud (main session)

### EX-M11-03 · M · Ex11.3 · Safe lazy initialization and configuration reload
- Status: `done` · Deps: SEC-M11-08, -09, -10 · needs: none
- Files touched: `modules/11-concurrency-threads-and-jmm.md` (region `EX-M11-03`), lab `m11/ex3/**` (main: starting code if any, and the solution; test: one test per criterion), `SOURCES.md`
- Inputs: [M11](modules/M11.md) §6 row Ex11.3; STYLE-GUIDE §7.1, §7.5, §8.1; [QUALITY-BAR](QUALITY-BAR.md) E; the sections it uses.
- Acceptance: QUALITY-BAR E1 anatomy; every M11 §6 criterion has a test `@DisplayName("Ex11.3 · …")` and every such test maps to a criterion (E2); concurrency criteria asserted as invariants over repeated runs (green 3 of 3) or bounded waits, never as one interleaving; the solution follows STYLE-GUIDE §7.1 (E4); Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261221-0601-claudecode-cloud (main session)

### EX-M11-04 · M · Ex11.4 · A request context that does not leak across pooled threads
- Status: `done` · Deps: SEC-M11-11, -12 · needs: none
- Files touched: `modules/11-concurrency-threads-and-jmm.md` (region `EX-M11-04`), lab `m11/ex4/**` (main: starting code if any, and the solution; test: one test per criterion), `SOURCES.md`
- Inputs: [M11](modules/M11.md) §6 row Ex11.4; STYLE-GUIDE §7.1, §7.5, §8.1; [QUALITY-BAR](QUALITY-BAR.md) E; the sections it uses.
- Acceptance: QUALITY-BAR E1 anatomy; every M11 §6 criterion has a test `@DisplayName("Ex11.4 · …")` and every such test maps to a criterion (E2); concurrency criteria asserted as invariants over repeated runs (green 3 of 3) or bounded waits, never as one interleaving; the solution follows STYLE-GUIDE §7.1 (E4); Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261221-1201-claudecode-cloud (main session)

### CLOSE-M11 · M
- Status: `done` · Deps: every SEC, QB and EX task of M11 · needs: none
- Files touched: `modules/11-concurrency-threads-and-jmm.md` (the three `CLOSE-M11` regions: Summary, Check your understanding, Connections), `PROGRESS.md` (row 11), `_meta/sources/*.md` (status `written` for the primary rows listed in M11 §3), `_meta/sources/NEW-TOPICS.md` (the two 11 rows, if that file tracks status), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: the whole module; [M11](modules/M11.md) §2, §3; STYLE-GUIDE §2.3, §9; [QUALITY-BAR](QUALITY-BAR.md) (all items).
- Acceptance: QUALITY-BAR F1–F4 and every other item checked with its command, one line per item in the LOG; `grep -c 'TASK:' modules/11-concurrency-threads-and-jmm.md` prints 0; every ledger row of M11 §3 whose primary target is 11 is `written` with its question or section (secondary rows untouched); every incoming promise listed in M11 §2 lands on a section or question of 11 that answers it, or a HOUSE task is queued to narrow or fix those links (as HOUSE-26 and HOUSE-27 did for 10); the SOURCES.md 11 block holds every URL of the module; Standard checks row 8 (full build, `-DexcludedGroups=docker` if Docker is absent) plus rows 4, 5, 6; module-stats row 11 has no flag.
- Done by: S20261221-1801-claudecode-cloud (main session)

### HOUSE-30 · S · Incoming links to 11 from 01, 02, 04, 05 narrowed to their sections, one wrong promise reworded (found by CLOSE-M11)
- Status: `done` · Deps: CLOSE-M11 · needs: none
- Files touched: `modules/01-java-oop-fundamentals.md`, `modules/02-java-equality-immutability-records.md`, `modules/04-java-collections-internals.md`, `modules/05-java-lambdas-streams-optional.md` (link targets and link text only, at the sentences listed below, plus the one rewording in 02 l.1420), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: [M11](modules/M11.md) §2 "Incoming promises"; the 11 section headings; the sentences below (line numbers as of 2026-12-21; find each by its quoted words if they moved).
- Finding: every in-text link into 11 targets the module file without an anchor. CLOSE-M11 checked each promise against the module. Section anchors (module `11-concurrency-threads-and-jmm.md`): §4 `#4-interruption-cooperative-cancellation-and-interruptedexception`, §5 `#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write`, §6 `#6-synchronized-monitors-intrinsic-locks-and-reentrancy`, §7 `#7-wait-notify-and-notifyall-guarded-blocks-and-spurious-wake-ups`, §8 `#8-the-java-memory-model-visibility-reordering-and-happens-before`, §10 `#10-safe-publication-final-fields-and-double-checked-locking`, §12 `#12-thread-safety-strategies-confinement-immutability-and-synchronization`.
  - → §4: 05 l.1140 ("thread interruption is [11]'s"); 05 l.2288 ("Interruption itself is [11]'s").
  - → §5: 01 l.436 ("across threads it becomes a data race"); 05 l.245 ("Why the unsynchronized increment loses updates"); 05 l.1093 ("why unsynchronized writes lose updates").
  - → §7: 01 l.738 (`wait`, `notify`, `notifyAll`: "the monitor's condition queue").
  - → §8: 04 l.485 ("A map shared between threads without a lock has a data race"); 04 l.3383 (`modCount` "may not be visible to the iterator"); 05 l.242 ("the memory model is [11]'s subject"); 05 l.2770 ("the JLS memory model's ordering").
  - → §10: 02 l.699 ("Publication and the happens-before rules behind it"); 02 l.808 ("without safe publication").
  - → §12: 01 l.1197 ("so tests depend on order and threads contend"); 02 l.2093 ("safe sharing is [11]'s subject").
  - Wrong promise: 02 l.1420 ("Thread dumps and monitors are in [11]"): 11 teaches monitors (§6) but not thread dumps, which are 10 §7 (`10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention`). Reword to "Monitors are in 11 § 6; thread dumps are in 10 § 7", each a link to its section anchor.
  - Unchanged (module-level by design): 01 header `Leads to` l.5, 01 Connections l.3061, 02 Connections l.2712, 04 Connections l.3464, 05 Connections l.3281.
- Acceptance: each listed link targets its section anchor (link text `11 § N`); the rewording adds no new fact; `grep -c '11-concurrency-threads-and-jmm.md)' modules/0[1245]*.md` counts only the unchanged lines; `node java-backend-guide/labs/tools/check-links.mjs --planned java-backend-guide` exits 0.
- Done by: S20261221-1801-claudecode-cloud (main session)

### HOUSE-31 · S · Incoming links to 11 from 06, 08, 09, 10 narrowed to their sections (found by CLOSE-M11)
- Status: `done` · Deps: CLOSE-M11 · needs: none
- Files touched: `modules/06-java-exceptions-strings-io.md`, `modules/08-jvm-memory-and-class-loading.md`, `modules/09-jvm-garbage-collection.md`, `modules/10-jvm-performance-and-troubleshooting.md` (link targets and link text only, at the sentences listed below), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: as HOUSE-30.
- Finding: as HOUSE-30. Further anchors: §2 `#2-creating-and-starting-threads-thread-runnable-callable-daemons-and-priorities`, §9 `#9-volatile-visibility-and-ordering-without-atomicity`, §11 `#11-threadlocal-per-thread-state-leaks-in-pools-and-inheritablethreadlocal`.
  - → §2: 06 l.229 ("covers daemon threads").
  - → §4: 06 l.364 ("covers interruption", `close()` and `InterruptedException`); 06 l.612 ("How interruption works, and which blocking calls respond to it"); 06 l.689 ("covers interruption").
  - → §6: 08 l.211 ("Locking and the monitor are [11]'s subject"); 08 l.1745 ("How monitors behave is [11]'s subject").
  - → §8: 08 l.1161 (`VarHandle` "memory-ordering modes are [11]'s and [12]'s": §8's "Below `volatile`: `VarHandle` access modes and fences" paragraph).
  - → §9: 06 l.1160 ("visibility between threads is `volatile`'s job").
  - → §10: 08 l.666 and l.2153 (double-checked locking and why its field must be `volatile`); 08 l.1915 ("Whether that thread sees the constructor's writes").
  - → §11: 08 l.824 ("`ThreadLocal` itself is [11]'s"); 09 l.207 and l.1959; 10 l.1879, l.2612, l.3859, l.4071 (`ThreadLocal` values on pooled threads).
  - → §12: 08 l.1628 ("A local *reference* is still only a pointer").
  - Unchanged (module-level by design): 06 Connections l.3180, 08 header `Leads to` l.5, 08 Connections l.4010, 09 header `Leads to` l.5, 09 Connections l.4111, 10 header `Leads to` l.5, 10 Connections `Read next` l.5240.
- Acceptance: each listed link targets its section anchor (link text `11 § N`); `grep -c '11-concurrency-threads-and-jmm.md)' modules/0[689]*.md modules/10-*.md` counts only the unchanged lines; `node java-backend-guide/labs/tools/check-links.mjs --planned java-backend-guide` exits 0.
- Done by: S20261221-1801-claudecode-cloud (main session)

### REVIEW-M11 · L
- Status: `done` · Deps: CLOSE-M11 · needs: none
- Files touched: `_meta/reviews/REVIEW-M11.md`, `_meta/TASKS.md` (FIX tasks), `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: RUN.md §4 (independent review); the module file; [M11](modules/M11.md); STYLE-GUIDE; [QUALITY-BAR](QUALITY-BAR.md).
- Acceptance: run in a session different from every `Done by` session of M11's tasks, or by a fresh read-only subagent given only the module path, QUALITY-BAR, STYLE-GUIDE and M11; every finding has a severity, location and fix, and becomes a FIX task or a recorded rejection.
- Done by: S20261222-0001-claudecode-cloud (five fresh read-only general-purpose subagents on sonnet, one per line range, in a session other than every M11 module-task `Done by`; the main session transcribed their verdicts into [REVIEW-M11](reviews/REVIEW-M11.md): CHANGES_REQUIRED, 4 BLOCKER · 4 MAJOR · 25 MINOR · 17 NIT → FIX-M11-01..08; no rejection)

### FIX-M11-01 · M · Interrupt, scoped-value, `Callable`, `Thread`-subclass, `setDaemon`, `join` and `ThreadLocal` claims (REVIEW-M11 findings 23–27, 29–33)
- Status: `done` · Deps: REVIEW-M11 · needs: none
- Files touched: `modules/11-concurrency-threads-and-jmm.md` (Summary l.3530, §11 l.2984/l.3222/l.3227, Q11.04, Q11.05, Q11.08, Q11.09 only); if a claim gets a new lab test, `labs/concurrency/src/test/java/dev/interview/concurrency/m11/` (the test file named in the LOG), `_meta/reviews/REVIEW-M11.md` (Resolutions), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: REVIEW-M11 findings 23–27 and 29–33; JEP 506 (Rebinding scoped values); `Thread.setDaemon`, `Thread.join`, `ThreadLocal` and `ThreadLocalMap` source in `/opt/jdk-25/lib/src.zip`; JLS 25 §17.4.4; `BlockingCallsTest` display names; Q11.09 table.
- Acceptance: each finding's text is corrected as its Fix says (or better), every changed claim has a basis tag (a lab test for any new behavioral claim); no new fact without a basis; `node java-backend-guide/labs/tools/check-links.mjs --planned java-backend-guide` exits 0; Standard checks row 6 row 11 flags none; Standard checks rows 3 and 4 for `concurrency` exit 0 if Java changed.
- Done by: S20261222-0001-claudecode-cloud (main session)

### FIX-M11-02 · S · `notify` does not inflate; §6–§9 version notes, dashboard numbers, 08 link, CAS gloss (REVIEW-M11 findings 15–18, 21, 22)
- Status: `done` · Deps: REVIEW-M11 · needs: none
- Files touched: `modules/11-concurrency-threads-and-jmm.md` (l.1455, l.1763, l.1770, l.1790, l.1857, l.2291, l.2551 only), `_meta/reviews/REVIEW-M11.md` (Resolutions), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: REVIEW-M11 findings 15–18, 21, 22; jdk-25-ga `src/hotspot/share/runtime/synchronizer.cpp` (raw.githubusercontent.com) l.779–832; JSR 133 FAQ; module 08 Q08.05 anchor.
- Acceptance: no text says `notify` inflates a lock; the dashboard number agrees with one 3 s call at a time; the `UseBiasedLocking` link targets `08-jvm-memory-and-class-loading.md#q08-05`; l.2291 and l.2551 say what changed in Java 5 with a basis tag; CAS is glossed at first use; `node java-backend-guide/labs/tools/check-links.mjs --planned java-backend-guide` exits 0; Standard checks row 6 row 11 flags none.
- Done by: S20261222-0001-claudecode-cloud (main session)

### FIX-M11-03 · M · §1–§5 corrections: interrupt test account, Security items, state diagram, markers, monitor gloss, basis tags (REVIEW-M11 findings 1–5, 8–13)
- Status: `done` · Deps: REVIEW-M11 · needs: none
- Files touched: `modules/11-concurrency-threads-and-jmm.md` (§1–§5 only), `_meta/reviews/REVIEW-M11.md` (Resolutions), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: REVIEW-M11 findings 1–5 and 8–13; `m11/s04/BlockingCallsTest`, `CancellationTest`, `m11/s03/ThreadStatesTest`, `m11/s05/ReadModifyWriteTest` (read-only); STYLE-GUIDE §4.1, §4.2; the l.449 and l.1089 markers.
- Acceptance: l.866 and l.872 describe only what the named tests assert; the two Security items use the corrected numbers and attack name; the Mermaid state diagram has the `TIMED_WAITING --> BLOCKED` edge and correct interrupt edges; status markers at the first mention of `getId`, `stop`, `suspend`; "monitor" glossed before §3 relies on it; l.111, l.198, l.200 tagged; l.1369/l.1393 no longer cite a Lab tag for manual runs; the Legacy/Version notes repetition reduced; `UserThreadProbe` has numbered steps; `node java-backend-guide/labs/tools/check-links.mjs --planned java-backend-guide` exits 0; Standard checks row 6 row 11 flags none.
- Done by: S20261222-0001-claudecode-cloud (main session)

### FIX-M11-04 · M · Question-bank corrections Q11.11–Q11.30: javac `[identity]` warning, `jdeprscan` on removed methods, Q11.18/.20/.26/.30 details (REVIEW-M11 findings 36–41, 44, 45)
- Status: `done` · Deps: REVIEW-M11 · needs: none
- Files touched: `modules/11-concurrency-threads-and-jmm.md` (Q11.11, Q11.13, Q11.15, Q11.18, Q11.20, Q11.26, Q11.30 only); if the `[identity]` warning is asserted in the lab, `labs/concurrency/src/test/java/dev/interview/concurrency/m11/outputs/Q11OutputsTest.java` (one new test), `_meta/reviews/REVIEW-M11.md` (Resolutions), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: REVIEW-M11 findings 36–41, 44, 45; javac 25 lint categories (`javac --help-lint`); `jdeprscan` man page (JDK 25); module 07 l.1843; `Q11OutputsTest` `q11_20_latchEdge`, `SharedFormatterTest` (read-only unless the new test is added).
- Acceptance: Q11.15's follow-up states the javac 25 `[identity]` warning for value-based classes (basis: a lab test or a recorded javac run) and keeps "no warning" only for ordinary non-final fields; Q11.11's `jdeprscan` advice is verified for the JDK it names or reduced to what JDK 25 was observed to do; findings 38–41, 44, 45 corrected as their Fix says; `node java-backend-guide/labs/tools/check-links.mjs --planned java-backend-guide` exits 0; Standard checks row 6 row 11 flags none; Standard checks rows 3 and 4 for `concurrency` exit 0 if Java changed.
- Done by: S20261222-0001-claudecode-cloud (main session; also touched `SOURCES.md`, 2 URLs under 11, see LOG)

### FIX-M11-05 · M · Tests of the broken double-checked-locking holders assert one racy outcome (REVIEW-M11 findings 19, 42)
- Status: `done` · Deps: REVIEW-M11 · needs: none
- Files touched: `labs/concurrency/src/test/java/dev/interview/concurrency/m11/s10/DoubleCheckedLockingTest.java` (`brokenLazyValue_alsoCreatesOnce` only), `labs/concurrency/src/test/java/dev/interview/concurrency/m11/outputs/Q11OutputsTest.java` (`q11_25_constructOnce` only), `modules/11-concurrency-threads-and-jmm.md` (l.2918, Q11.25 l.4952–4954 only), `_meta/reviews/REVIEW-M11.md` (Resolutions), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: REVIEW-M11 findings 19, 42; STYLE-GUIDE §7.5 (nondeterministic tests assert an invariant or the permitted set); the `BrokenLazyValue` and `BrokenRateTable` sources (read-only).
- Acceptance: for the broken holders the tests assert only the guaranteed invariant (one construction; every non-null result is the same object; `null` permitted) and their display names say so; the module text claims no more than the tests assert; Standard checks rows 3 and 4 for `concurrency` exit 0; `node java-backend-guide/labs/tools/check-links.mjs --planned java-backend-guide` exits 0; Standard checks row 6 row 11 flags none.
- Done by: S20261222-0001-claudecode-cloud (main session)

### FIX-M11-06 · S · Reader-facing bookkeeping: callout label, task ID in `ThreadStates`, SYLLABUS/STYLE-GUIDE references, "the source" wording (REVIEW-M11 findings 6, 7, 14, 20/47, 28, 43)
- Status: `done` · Deps: REVIEW-M11 · needs: none
- Files touched: `modules/11-concurrency-threads-and-jmm.md` (l.264, l.547, l.672–673, l.2169, l.2283, l.2639, l.2721, l.3549, l.3553, l.3889, l.3928, l.3969, l.4954 only), `labs/concurrency/src/test/java/dev/interview/concurrency/m11/support/ThreadStates.java` (comment only), `_meta/reviews/REVIEW-M11.md` (Resolutions), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: REVIEW-M11 findings 6, 7, 14, 20, 28, 43, 47; STYLE-GUIDE §6 (fixed callout labels).
- Acceptance: `grep -cE 'SYLLABUS|STYLE-GUIDE|SEC-M11|the source (answer|table)|source errors' modules/11-concurrency-threads-and-jmm.md` → 0 outside `<!-- ledger -->` comments; the l.547 callout reads `**Framework vs language.**`; the `ThreadStates` Complete is byte-identical to its file again; Standard checks rows 3 and 4 for `concurrency` exit 0 (comment change); `node java-backend-guide/labs/tools/check-links.mjs --planned java-backend-guide` exits 0; Standard checks row 6 row 11 flags none.
- Done by: S20261222-0001-claudecode-cloud (main session)

### FIX-M11-07 · M · `(M11 §N)` comments in lab sources and displayed snippets (REVIEW-M11 finding 48)
- Status: `done` · Deps: REVIEW-M11 · needs: none
- Files touched: the `labs/concurrency/src/{main,test}/java/dev/interview/concurrency/m11/**` files whose comments contain `(M11 §` (68 files at review time; comments only), `modules/11-concurrency-threads-and-jmm.md` (the 54 snippet lines only), `_meta/reviews/REVIEW-M11.md` (Resolutions), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: REVIEW-M11 finding 48; STYLE-GUIDE §7 (Completes byte-identical, Excerpts in order).
- Acceptance: `grep -rc '(M11 §' labs/concurrency/src modules/11-concurrency-threads-and-jmm.md` → 0; every Complete is byte-identical to its file and every Excerpt in order (re-run the snippet check); Standard checks rows 3 and 4 for `concurrency` exit 0; `node java-backend-guide/labs/tools/check-links.mjs --planned java-backend-guide` exits 0; Standard checks row 6 row 11 flags none.
- Done by: S20261222-0001-claudecode-cloud (main session)

### FIX-M11-08 · M · Exercises and references: `cleanUp()` that throws, `invokeAll`/`invokeAny` test, contrast test named, Connections layout, §12 source links, Spring Security tags (REVIEW-M11 findings 34, 35, 46, 49, 50, 51)
- Status: `done` · Deps: REVIEW-M11 · needs: none
- Files touched: `modules/11-concurrency-threads-and-jmm.md` (§12 l.3282/l.3488, l.3206/l.3213, Ex11.1, Ex11.4, Connections only), `labs/concurrency/src/main/java/dev/interview/concurrency/m11/ex1/ReportWorker.java` (or the `Job` contract), `labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex1/` (one new test), `labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex4/ContextualExecutorTest.java` (one new test), `SOURCES.md` (Spring Security 7.1.2 URLs under 11, if new), `_meta/reviews/REVIEW-M11.md` (Resolutions), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: REVIEW-M11 findings 34, 35, 46, 49, 50, 51; Ex11.1 and Ex11.4 text and labs; Spring Security 7.1.2 tagged sources.
- Acceptance: a throwing `cleanUp()` is either handled (reported to the listener, next job runs, interrupt status kept) with a test, or excluded by the stated contract and Constraints; `invokeAll`/`invokeAny` propagate the context under a named criterion-2 test; bullet (3) names `swallowingJobHidesTheRequest`; Connections "Builds on" split into sub-bullets; §12 classes and the two Src tags linked; snippets of changed lab files re-copied (Completes byte-identical); Standard checks rows 3 and 4 for `concurrency` exit 0; `node java-backend-guide/labs/tools/check-links.mjs --planned java-backend-guide` exits 0; Standard checks row 6 row 11 flags none.
- Done by: S20261222-0001-claudecode-cloud (main session)

### PLAN-M12 · M
- Status: `done` · Deps: G1 (ticked), REVIEW-M11 fixes done (FIX-M11-01..08, HOUSE-32) · needs: none
- Files touched: `_meta/modules/M12.md`, `modules/12-concurrency-locks-atomics-collections.md` (skeleton with `<!-- TASK: <ID> -->` regions, STYLE-GUIDE §2.4), `labs/concurrency/src/test/java/dev/interview/concurrency/m12/smoke/**` (smoke test; the lab exists since PLAN-M11, no new dependency), `_meta/TASKS.md` (append SEC, QB, EX, CLOSE, REVIEW tasks), `_meta/STATE.md`, `_meta/LOG.md`, `PROGRESS.md` (row 12 `writing`)
- Inputs: RUN.md §9; SYLLABUS §1 row 12, §4 module 12 checklist (and the 04, 10, 11, 13, 14 checklists for boundaries); STYLE-GUIDE; [QUALITY-BAR](QUALITY-BAR.md); ledger rows targeting 12; the `### Q` headings of modules 01 to 11 and 17; [M11](modules/M11.md) as the shape reference; every planned link into 12 from the existing modules.
- Acceptance: the RUN.md §9 outputs 1 to 4; breadth gate (every SYLLABUS 12 checkbox and every ledger row targeting 12 has a section, a question or a recorded reason); the skeleton has every heading and anchor; Standard checks rows 3 (no Docker needed), 4, 5, 6 pass for `concurrency`; SEC, QB, EX, CLOSE, REVIEW tasks appended with inputs, files, `needs:` and acceptance.
- Done by: S20261222-0601-claudecode-cloud (main session; smoke test written with the plan: first run failed on a test bug (a timed latch wait reports `TIMED_WAITING`, the loop waited for `WAITING`), fixed with a latch hand-shake, then green 3 of 3)

Appended by PLAN-M12 (S20261222-0601-claudecode-cloud). Plan: [M12](modules/M12.md). Shared rules for every task below: write only inside the task's own `<!-- TASK: <ID> -->` region(s) of `modules/12-concurrency-locks-atomics-collections.md`, in one edit at the end (the marker lines go too, STYLE-GUIDE §2.4); lab paths are under `labs/concurrency/src/{main,test}/java/dev/interview/concurrency/m12/` (main and test mirror each other); `dev.interview.testsupport.*` (`ChildJvm`, `OutputCapture`, `InMemoryCompiler`) and `dev.interview.concurrency.m11.support.ThreadStates` are read-only, and `m12.support.Threads` is created only by SEC-M12-01 and read-only afterwards; threads in tests are coordinated with latches, barriers or `join`, never `Thread.sleep` for ordering, and every started thread is ended (M12 §1 "Nondeterminism"); racy programs are asserted only against their permitted set and what the JMM or a weakly consistent view permits is claimed from the JLS or the Javadoc only (STYLE-GUIDE §7.5; no jcstress, no JMH); invariant tests are kept only if green in 3 of 3 full runs; HotSpot-specific statements say "in HotSpot"; `SOURCES.md` under a "12 concurrency-locks-atomics-collections" heading for every new URL; `VERSIONS.md` only to append a "Java concurrency JEPs" row for a JEP the section cites that is not there yet; `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md` for bookkeeping. No task needs Docker or vision. No new lab dependency. No length target (SYLLABUS §9 decision 21). Every task that writes Java follows the java-workflow skill where the harness has it; otherwise tests first in the main session.

### SEC-M12-01 · M · §1 `Lock` and `ReentrantLock`: explicit locking and how it compares with `synchronized`
- Status: `done` · Deps: PLAN-M12 · needs: none
- Files touched: `modules/12-concurrency-locks-atomics-collections.md` (region `SEC-M12-01`), lab `m12/s01/**`, plus `labs/concurrency/src/test/java/dev/interview/concurrency/m12/support/Threads.java` (new, read-only afterwards), `VERSIONS.md` (only to append a "Java concurrency JEPs" row), `SOURCES.md`
- Inputs: [M12](modules/M12.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §1; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section (for §1: the last 40 lines of 11 §6 and 11 §7, whose tools this module replaces); [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources, linked as `jdk-25-ga` GitHub blob URLs; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; docs.oracle.com and openjdk.org (with `curl`) for the JLS 25, the Java 25 Javadoc, JEPs and release notes.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M12 §2 linked, not re-taught; every named test exists and passes (invariant tests green in 3 of 3 runs before they are kept; no test asserts that a race, a starvation or a reordering happens); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261222-1201-claudecode-cloud (main session)

### SEC-M12-02 · M · §2 `Condition`, `LockSupport` and the `AbstractQueuedSynchronizer`
- Status: `done` · Deps: SEC-M12-01 (`m12.support.Threads`) · needs: none
- Files touched: `modules/12-concurrency-locks-atomics-collections.md` (region `SEC-M12-02`), lab `m12/s02/**`, `VERSIONS.md` (only to append a "Java concurrency JEPs" row), `SOURCES.md`
- Inputs: [M12](modules/M12.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §2; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section (for §1: the last 40 lines of 11 §6 and 11 §7, whose tools this module replaces); [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources, linked as `jdk-25-ga` GitHub blob URLs; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; docs.oracle.com and openjdk.org (with `curl`) for the JLS 25, the Java 25 Javadoc, JEPs and release notes.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M12 §2 linked, not re-taught; every named test exists and passes (invariant tests green in 3 of 3 runs before they are kept; no test asserts that a race, a starvation or a reordering happens); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261222-1801-claudecode-cloud (main session)

### SEC-M12-03 · M · §3 `ReadWriteLock` and `StampedLock`: shared reads and optimistic reads
- Status: `done` · Deps: SEC-M12-01 (`m12.support.Threads`) · needs: none
- Files touched: `modules/12-concurrency-locks-atomics-collections.md` (region `SEC-M12-03`), lab `m12/s03/**`, `VERSIONS.md` (only to append a "Java concurrency JEPs" row), `SOURCES.md`
- Inputs: [M12](modules/M12.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §3; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section (for §1: the last 40 lines of 11 §6 and 11 §7, whose tools this module replaces); [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources, linked as `jdk-25-ga` GitHub blob URLs; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; docs.oracle.com and openjdk.org (with `curl`) for the JLS 25, the Java 25 Javadoc, JEPs and release notes.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M12 §2 linked, not re-taught; every named test exists and passes (invariant tests green in 3 of 3 runs before they are kept; no test asserts that a race, a starvation or a reordering happens); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261223-0001-claudecode-cloud (main session)

### SEC-M12-04 · M · §4 Deadlock, livelock and starvation: conditions, lock ordering and detection
- Status: `done` · Deps: SEC-M12-01 (`m12.support.Threads`) · needs: none
- Files touched: `modules/12-concurrency-locks-atomics-collections.md` (region `SEC-M12-04`), lab `m12/s04/**`, `VERSIONS.md` (only to append a "Java concurrency JEPs" row), `SOURCES.md`
- Inputs: [M12](modules/M12.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §4; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section (for §1: the last 40 lines of 11 §6 and 11 §7, whose tools this module replaces); [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources, linked as `jdk-25-ga` GitHub blob URLs; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; docs.oracle.com and openjdk.org (with `curl`) for the JLS 25, the Java 25 Javadoc, JEPs and release notes.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M12 §2 linked, not re-taught; every named test exists and passes (invariant tests green in 3 of 3 runs before they are kept; no test asserts that a race, a starvation or a reordering happens); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261223-0601-claudecode-cloud (main session)

### SEC-M12-05 · M · §5 Atomics and compare-and-set: `AtomicInteger`, `AtomicReference` and the ABA problem
- Status: `done` · Deps: SEC-M12-01 (`m12.support.Threads`) · needs: none
- Files touched: `modules/12-concurrency-locks-atomics-collections.md` (region `SEC-M12-05`), lab `m12/s05/**`, `VERSIONS.md` (only to append a "Java concurrency JEPs" row), `SOURCES.md`
- Inputs: [M12](modules/M12.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §5; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section (for §1: the last 40 lines of 11 §6 and 11 §7, whose tools this module replaces); [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources, linked as `jdk-25-ga` GitHub blob URLs; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; docs.oracle.com and openjdk.org (with `curl`) for the JLS 25, the Java 25 Javadoc, JEPs and release notes.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M12 §2 linked, not re-taught; every named test exists and passes (invariant tests green in 3 of 3 runs before they are kept; no test asserts that a race, a starvation or a reordering happens); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261223-1201-claudecode-cloud (main session)

### SEC-M12-06 · M · §6 `VarHandle`: atomic access to fields and arrays, and memory-ordering modes
- Status: `done` · Deps: SEC-M12-01 (`m12.support.Threads`) · needs: none
- Files touched: `modules/12-concurrency-locks-atomics-collections.md` (region `SEC-M12-06`), lab `m12/s06/**`, `VERSIONS.md` (only to append a "Java concurrency JEPs" row), `SOURCES.md`
- Inputs: [M12](modules/M12.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §6; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section (for §1: the last 40 lines of 11 §6 and 11 §7, whose tools this module replaces); [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources, linked as `jdk-25-ga` GitHub blob URLs; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; docs.oracle.com and openjdk.org (with `curl`) for the JLS 25, the Java 25 Javadoc, JEPs and release notes.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M12 §2 linked, not re-taught; every named test exists and passes (invariant tests green in 3 of 3 runs before they are kept; no test asserts that a race, a starvation or a reordering happens); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261223-1801-claudecode-cloud (main session)

### SEC-M12-07 · M · §7 Contention: `LongAdder`, striping and false sharing (`@Contended`)
- Status: `done` · Deps: SEC-M12-01 (`m12.support.Threads`) · needs: none
- Files touched: `modules/12-concurrency-locks-atomics-collections.md` (region `SEC-M12-07`), lab `m12/s07/**`, `VERSIONS.md` (only to append a "Java concurrency JEPs" row), `SOURCES.md`
- Inputs: [M12](modules/M12.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §7; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section (for §1: the last 40 lines of 11 §6 and 11 §7, whose tools this module replaces); [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources, linked as `jdk-25-ga` GitHub blob URLs; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; docs.oracle.com and openjdk.org (with `curl`) for the JLS 25, the Java 25 Javadoc, JEPs and release notes.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M12 §2 linked, not re-taught; every named test exists and passes (invariant tests green in 3 of 3 runs before they are kept; no test asserts that a race, a starvation or a reordering happens); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261224-0001-claudecode-cloud (main session)

### SEC-M12-08 · L · §8 `ConcurrentHashMap` internals, and what a plain `HashMap` does under concurrent writes
- Status: `done` · Deps: SEC-M12-01 (`m12.support.Threads`) · needs: none
- Files touched: `modules/12-concurrency-locks-atomics-collections.md` (region `SEC-M12-08`), lab `m12/s08/**`, `VERSIONS.md` (only to append a "Java concurrency JEPs" row), `SOURCES.md`
- Inputs: [M12](modules/M12.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §8; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section (for §1: the last 40 lines of 11 §6 and 11 §7, whose tools this module replaces); [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources, linked as `jdk-25-ga` GitHub blob URLs; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; docs.oracle.com and openjdk.org (with `curl`) for the JLS 25, the Java 25 Javadoc, JEPs and release notes.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M12 §2 linked, not re-taught; every named test exists and passes (invariant tests green in 3 of 3 runs before they are kept; no test asserts that a race, a starvation or a reordering happens); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261224-0601-claudecode-cloud (main session)

### SEC-M12-09 · M · §9 Copy-on-write collections, concurrent skip lists and non-blocking queues
- Status: `done` · Deps: SEC-M12-01 (`m12.support.Threads`) · needs: none
- Files touched: `modules/12-concurrency-locks-atomics-collections.md` (region `SEC-M12-09`), lab `m12/s09/**`, `VERSIONS.md` (only to append a "Java concurrency JEPs" row), `SOURCES.md`
- Inputs: [M12](modules/M12.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §9; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section (for §1: the last 40 lines of 11 §6 and 11 §7, whose tools this module replaces); [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources, linked as `jdk-25-ga` GitHub blob URLs; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; docs.oracle.com and openjdk.org (with `curl`) for the JLS 25, the Java 25 Javadoc, JEPs and release notes.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M12 §2 linked, not re-taught; every named test exists and passes (invariant tests green in 3 of 3 runs before they are kept; no test asserts that a race, a starvation or a reordering happens); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261224-1201-claudecode-cloud (main session; Claude Code cloud scheduled task)

### SEC-M12-10 · M · §10 Blocking queues: `ArrayBlockingQueue`, `LinkedBlockingQueue`, `SynchronousQueue`, `DelayQueue` and producer–consumer
- Status: `done` · Deps: SEC-M12-01 (`m12.support.Threads`) · needs: none
- Files touched: `modules/12-concurrency-locks-atomics-collections.md` (region `SEC-M12-10`), lab `m12/s10/**`, `VERSIONS.md` (only to append a "Java concurrency JEPs" row), `SOURCES.md`
- Inputs: [M12](modules/M12.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §10; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section (for §1: the last 40 lines of 11 §6 and 11 §7, whose tools this module replaces); [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources, linked as `jdk-25-ga` GitHub blob URLs; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; docs.oracle.com and openjdk.org (with `curl`) for the JLS 25, the Java 25 Javadoc, JEPs and release notes.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M12 §2 linked, not re-taught; every named test exists and passes (invariant tests green in 3 of 3 runs before they are kept; no test asserts that a race, a starvation or a reordering happens); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261224-1801-claudecode-cloud (Claude Code cloud scheduled task, cloud default model)

### SEC-M12-11 · M · §11 Synchronizers: `CountDownLatch`, `CyclicBarrier`, `Semaphore`, `Phaser` and `Exchanger`
- Status: `done` · Deps: SEC-M12-01 (`m12.support.Threads`) · needs: none
- Files touched: `modules/12-concurrency-locks-atomics-collections.md` (region `SEC-M12-11`), lab `m12/s11/**`, `VERSIONS.md` (only to append a "Java concurrency JEPs" row), `SOURCES.md`
- Inputs: [M12](modules/M12.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §11; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section (for §1: the last 40 lines of 11 §6 and 11 §7, whose tools this module replaces); [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources, linked as `jdk-25-ga` GitHub blob URLs; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; docs.oracle.com and openjdk.org (with `curl`) for the JLS 25, the Java 25 Javadoc, JEPs and release notes.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M12 §2 linked, not re-taught; every named test exists and passes (invariant tests green in 3 of 3 runs before they are kept; no test asserts that a race, a starvation or a reordering happens); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261225-0001-claudecode-cloud (main session; Claude Code cloud scheduled task)

### SEC-M12-12 · M · §12 Finding contention and races in production, and testing concurrent code
- Status: `done` · Deps: SEC-M12-01 (`m12.support.Threads`) · needs: none
- Files touched: `modules/12-concurrency-locks-atomics-collections.md` (region `SEC-M12-12`), lab `m12/s12/**`, `VERSIONS.md` (only to append a "Java concurrency JEPs" row), `SOURCES.md`
- Inputs: [M12](modules/M12.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §12; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of the preceding written section (for §1: the last 40 lines of 11 §6 and 11 §7, whose tools this module replaces); [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources, linked as `jdk-25-ga` GitHub blob URLs; `raw.githubusercontent.com/openjdk/jdk/jdk-25-ga/src/hotspot/…` for HotSpot sources; docs.oracle.com and openjdk.org (with `curl`) for the JLS 25, the Java 25 Javadoc, JEPs and release notes.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M12 §2 linked, not re-taught; every named test exists and passes (invariant tests green in 3 of 3 runs before they are kept; no test asserts that a race, a starvation or a reordering happens); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261225-0602-claudecode-cloud (main session)

### QB-M12-01 · M · Q12.01–Q12.08
- Status: `done` · Deps: SEC-M12-01, SEC-M12-02, SEC-M12-03 · needs: none
- Files touched: `modules/12-concurrency-locks-atomics-collections.md` (region `QB-M12-01`), lab `m12/outputs/**` (one `Q12_mm` main per Output question in the range; tests appended to `m12/outputs/Q12OutputsTest`, created by the first QB task that needs it), `SOURCES.md`
- Inputs: [M12](modules/M12.md) §3 (ledger rows and their Notes) and §5 (rows Q12.01–Q12.08); the sections the questions drill; STYLE-GUIDE §5, §7.4, §7.5; [QUALITY-BAR](QUALITY-BAR.md) D; the `### Q` headings of the linked modules (04, 10, 11) so nothing is repeated.
- Acceptance: each question has Short answer → Full explanation → Code (optional) → Follow-ups (≥ 2, answered) → Trap to avoid; Output short answers give the exact output or the permitted set plus 1–2 sentences of reasoning, each asserted by a `Q12.mm · …` test; `Production scenario` answers follow symptoms → ranked hypotheses → evidence → fix → prevention and name the concrete evidence; `<!-- ledger: … -->` lines list the rows of M12 §3 for each question, and the source errors in their Notes are corrected, not repeated; questions that cite section tests cite them, not re-prove them; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261225-1201-claudecode-cloud (main session)

### QB-M12-02 · M · Q12.09–Q12.16
- Status: `done` · Deps: SEC-M12-03 to SEC-M12-06 · needs: none
- Files touched: `modules/12-concurrency-locks-atomics-collections.md` (region `QB-M12-02`), lab `m12/outputs/**` (one `Q12_mm` main per Output question in the range; tests appended to `m12/outputs/Q12OutputsTest`, created by the first QB task that needs it), `SOURCES.md`
- Inputs: [M12](modules/M12.md) §3 (ledger rows and their Notes) and §5 (rows Q12.09–Q12.16); the sections the questions drill; STYLE-GUIDE §5, §7.4, §7.5; [QUALITY-BAR](QUALITY-BAR.md) D; the `### Q` headings of the linked modules (04, 10, 11) so nothing is repeated.
- Acceptance: each question has Short answer → Full explanation → Code (optional) → Follow-ups (≥ 2, answered) → Trap to avoid; Output short answers give the exact output or the permitted set plus 1–2 sentences of reasoning, each asserted by a `Q12.mm · …` test; `Production scenario` answers follow symptoms → ranked hypotheses → evidence → fix → prevention and name the concrete evidence; `<!-- ledger: … -->` lines list the rows of M12 §3 for each question, and the source errors in their Notes are corrected, not repeated; questions that cite section tests cite them, not re-prove them; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261225-1801-claudecode-cloud (main session)

### QB-M12-03 · M · Q12.17–Q12.24
- Status: `done` · Deps: SEC-M12-07, SEC-M12-08, SEC-M12-09 · needs: none
- Files touched: `modules/12-concurrency-locks-atomics-collections.md` (region `QB-M12-03`), lab `m12/outputs/**` (one `Q12_mm` main per Output question in the range; tests appended to `m12/outputs/Q12OutputsTest`, created by the first QB task that needs it), `SOURCES.md`
- Inputs: [M12](modules/M12.md) §3 (ledger rows and their Notes) and §5 (rows Q12.17–Q12.24); the sections the questions drill; STYLE-GUIDE §5, §7.4, §7.5; [QUALITY-BAR](QUALITY-BAR.md) D; the `### Q` headings of the linked modules (04, 10, 11) so nothing is repeated.
- Acceptance: each question has Short answer → Full explanation → Code (optional) → Follow-ups (≥ 2, answered) → Trap to avoid; Output short answers give the exact output or the permitted set plus 1–2 sentences of reasoning, each asserted by a `Q12.mm · …` test; `Production scenario` answers follow symptoms → ranked hypotheses → evidence → fix → prevention and name the concrete evidence; `<!-- ledger: … -->` lines list the rows of M12 §3 for each question, and the source errors in their Notes are corrected, not repeated; questions that cite section tests cite them, not re-prove them; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261226-0001-claudecode-cloud (main session)

### QB-M12-04 · M · Q12.25–Q12.30
- Status: `done` · Deps: SEC-M12-10, SEC-M12-11, SEC-M12-12 · needs: none
- Files touched: `modules/12-concurrency-locks-atomics-collections.md` (region `QB-M12-04`), lab `m12/outputs/**` (one `Q12_mm` main per Output question in the range; tests appended to `m12/outputs/Q12OutputsTest`, created by the first QB task that needs it), `SOURCES.md`
- Inputs: [M12](modules/M12.md) §3 (ledger rows and their Notes) and §5 (rows Q12.25–Q12.30); the sections the questions drill; STYLE-GUIDE §5, §7.4, §7.5; [QUALITY-BAR](QUALITY-BAR.md) D; the `### Q` headings of the linked modules (04, 10, 11) so nothing is repeated.
- Acceptance: each question has Short answer → Full explanation → Code (optional) → Follow-ups (≥ 2, answered) → Trap to avoid; Output short answers give the exact output or the permitted set plus 1–2 sentences of reasoning, each asserted by a `Q12.mm · …` test; `Production scenario` answers follow symptoms → ranked hypotheses → evidence → fix → prevention and name the concrete evidence; `<!-- ledger: … -->` lines list the rows of M12 §3 for each question, and the source errors in their Notes are corrected, not repeated; questions that cite section tests cite them, not re-prove them; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261226-0601-claudecode-cloud (main session)

### EX-M12-01 · M · Ex12.1 · Transfers between accounts without deadlock
- Status: `done` · Deps: the SEC tasks of §1, §4 · needs: none
- Files touched: `modules/12-concurrency-locks-atomics-collections.md` (region `EX-M12-01`), lab `m12/ex1/**` (main solution and tests), `SOURCES.md`
- Inputs: [M12](modules/M12.md) §6 row Ex12.1 (acceptance criteria), §1 (lab design); STYLE-GUIDE §7.1, §8.1; [QUALITY-BAR](QUALITY-BAR.md) E; the sections it drills.
- Acceptance: Problem → Constraints → Acceptance criteria → 1–2 hints → Worked solution (approach → code → criterion-by-criterion account) → Alternative approach + Trade-offs → Interviewer follow-ups (2–4, answered) → Tests link; every criterion has at least one `Ex12.1 · (k) …` test and every such test belongs to a criterion; the solution follows STYLE-GUIDE §7.1 (low cyclomatic complexity, ≤ 4 injected dependencies, patterns over long classes); invariant tests green in 3 of 3 runs; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261226-1201-claudecode-cloud (main session)

### EX-M12-02 · M · Ex12.2 · A permit-limited client with no leaked permits
- Status: `done` · Deps: the SEC tasks of §11, §1, §5 · needs: none
- Files touched: `modules/12-concurrency-locks-atomics-collections.md` (region `EX-M12-02`), lab `m12/ex2/**` (main solution and tests), `SOURCES.md`
- Inputs: [M12](modules/M12.md) §6 row Ex12.2 (acceptance criteria), §1 (lab design); STYLE-GUIDE §7.1, §8.1; [QUALITY-BAR](QUALITY-BAR.md) E; the sections it drills.
- Acceptance: Problem → Constraints → Acceptance criteria → 1–2 hints → Worked solution (approach → code → criterion-by-criterion account) → Alternative approach + Trade-offs → Interviewer follow-ups (2–4, answered) → Tests link; every criterion has at least one `Ex12.2 · (k) …` test and every such test belongs to a criterion; the solution follows STYLE-GUIDE §7.1 (low cyclomatic complexity, ≤ 4 injected dependencies, patterns over long classes); invariant tests green in 3 of 3 runs; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261226-1801-claudecode-cloud (main session)

### EX-M12-03 · M · Ex12.3 · A memoizing loader on `ConcurrentHashMap`
- Status: `done` · Deps: the SEC tasks of §8, §5, §7 · needs: none
- Files touched: `modules/12-concurrency-locks-atomics-collections.md` (region `EX-M12-03`), lab `m12/ex3/**` (main solution and tests), `SOURCES.md`
- Inputs: [M12](modules/M12.md) §6 row Ex12.3 (acceptance criteria), §1 (lab design); STYLE-GUIDE §7.1, §8.1; [QUALITY-BAR](QUALITY-BAR.md) E; the sections it drills.
- Acceptance: Problem → Constraints → Acceptance criteria → 1–2 hints → Worked solution (approach → code → criterion-by-criterion account) → Alternative approach + Trade-offs → Interviewer follow-ups (2–4, answered) → Tests link; every criterion has at least one `Ex12.3 · (k) …` test and every such test belongs to a criterion; the solution follows STYLE-GUIDE §7.1 (low cyclomatic complexity, ≤ 4 injected dependencies, patterns over long classes); invariant tests green in 3 of 3 runs; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261227-0001-claudecode-cloud (main session)

### EX-M12-04 · M · Ex12.4 · An ingest pipeline with back-pressure and a clean shutdown
- Status: `done` · Deps: the SEC tasks of §10, §11, §2 · needs: none
- Files touched: `modules/12-concurrency-locks-atomics-collections.md` (region `EX-M12-04`), lab `m12/ex4/**` (main solution and tests), `SOURCES.md`
- Inputs: [M12](modules/M12.md) §6 row Ex12.4 (acceptance criteria), §1 (lab design); STYLE-GUIDE §7.1, §8.1; [QUALITY-BAR](QUALITY-BAR.md) E; the sections it drills.
- Acceptance: Problem → Constraints → Acceptance criteria → 1–2 hints → Worked solution (approach → code → criterion-by-criterion account) → Alternative approach + Trade-offs → Interviewer follow-ups (2–4, answered) → Tests link; every criterion has at least one `Ex12.4 · (k) …` test and every such test belongs to a criterion; the solution follows STYLE-GUIDE §7.1 (low cyclomatic complexity, ≤ 4 injected dependencies, patterns over long classes); invariant tests green in 3 of 3 runs; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261227-0601-claudecode-cloud (main session)

### CLOSE-M12 · M
- Status: `done` · Deps: every SEC, QB and EX task of M12 · needs: none
- Files touched: `modules/12-concurrency-locks-atomics-collections.md` (the three `CLOSE-M12` regions: Summary, Check your understanding, Connections), `PROGRESS.md` (row 12), `_meta/sources/*.md` (status `written` for the primary rows listed in M12 §3), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: the whole module; [M12](modules/M12.md) §2, §3; STYLE-GUIDE §2.3, §9; [QUALITY-BAR](QUALITY-BAR.md) (all items).
- Acceptance: QUALITY-BAR F1–F4 and every other item checked with its command, one line per item in the LOG; `grep -c 'TASK:' modules/12-concurrency-locks-atomics-collections.md` prints 0; every ledger row of M12 §3 whose primary target is 12 is `written` with its question or section (secondary rows untouched); every incoming promise listed in M12 §2 lands on a section or question of 12 that answers it, or a HOUSE task is queued to narrow or fix those links (as HOUSE-30 and HOUSE-31 did for 11), including the three wrong targets M12 §2 lists (04 ~1201, ~1281; 11 ~6305); the SOURCES.md 12 block holds every URL of the module; Standard checks row 8 (full build, `-DexcludedGroups=docker` if Docker is absent) plus rows 4, 5, 6; module-stats row 12 has no flag.
- Done by: S20261227-1201-claudecode-cloud (main session; incoming-link mapping by one fresh read-only general-purpose subagent, spot-checked by the main session)

### HOUSE-40 · S · Incoming links to 12 from 04 narrowed to their sections, three wrong targets repointed (found by CLOSE-M12)
- Status: `done` · Deps: CLOSE-M12 · needs: none
- Files touched: `modules/04-java-collections-internals.md` (link targets and link text only, at the sentences listed below, plus the rewordings named here), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: [M12](modules/M12.md) §2 "Incoming promises"; the 12 section headings; the sentences below (line numbers as of 2026-12-27; find each by its words if they moved). Re-read each target section before changing a link: the mapping was made by a read-only subagent of CLOSE-M12 and spot-checked, not proven line by line.
- Finding: every in-text link into 12 targets the module file without an anchor (148 links on 146 lines in 02, 03, 04, 05, 06, 08, 10, 11). Section anchors (module `12-concurrency-locks-atomics-collections.md`): §1 `#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized`, §2 `#2-condition-locksupport-and-the-abstractqueuedsynchronizer`, §4 `#4-deadlock-livelock-and-starvation-conditions-lock-ordering-and-detection`, §5 `#5-atomics-and-compare-and-set-atomicinteger-atomicreference-and-the-aba-problem`, §6 `#6-varhandle-atomic-access-to-fields-and-arrays-and-memory-ordering-modes`, §7 `#7-contention-longadder-striping-and-false-sharing-contended`, §8 `#8-concurrenthashmap-internals-and-what-a-plain-hashmap-does-under-concurrent-writes`, §9 `#9-copy-on-write-collections-concurrent-skip-lists-and-non-blocking-queues`, §10 `#10-blocking-queues-arrayblockingqueue-linkedblockingqueue-synchronousqueue-delayqueue-and-producerconsumer`, §11 `#11-synchronizers-countdownlatch-cyclicbarrier-semaphore-phaser-and-exchanger`.
  - → §8: 04 l.368, l.485, l.503, l.624, l.632, l.682, l.961, l.1899, l.1924, l.1926, l.1988, l.2050, l.2436, l.2734 (closest answer: 12 has no lock-around-`LinkedHashMap` vs map-plus-expiry comparison; say only that the concurrent map behind that option is 12 §8's).
  - → §9: 04 l.289, l.963, l.1210, l.1282, l.1669, l.1765, l.1771, l.1776, l.2088, l.2209, l.2365, l.2473, l.2513.
  - → §10: 04 l.797, l.814, l.857, l.874, l.1772, l.2286.
  - → §7: 04 l.2935 ("designs that avoid one lock": §7's striped locks are the nearest; 12 has no LRU design, so the sentence must not promise one).
  - Wrong targets: 04 l.1201 (thread pools) → [13](13-concurrency-executors-and-completablefuture.md) ("thread pools are 13's subject"); 04 l.1281 (the common pool shared with `Arrays.parallelSort` and parallel streams) → `05-java-lambdas-streams-optional.md#8-parallel-streams-and-the-common-forkjoinpool`; 04 l.1152 (visibility of an unsynchronized shared view) → `11-concurrency-threads-and-jmm.md#8-the-java-memory-model-visibility-reordering-and-happens-before`.
  - Unchanged (module-level by design, or a promise spanning §8–§10): 04 header `Leads to` l.5, l.302, l.955, l.1010, l.1020, l.1269, l.1334, l.1351, l.1460, l.1468, l.3383, Read next l.3463.
- Acceptance: each listed link targets its section anchor (link text `12 § N`); rewordings add no new fact; the remaining bare `12-concurrency-locks-atomics-collections.md)` links in 04 are only the unchanged lines; `node java-backend-guide/labs/tools/check-links.mjs --planned java-backend-guide` exits 0.
- Done by: S20261227-1201-claudecode-cloud (main session, by script from the listed lines; each line checked to hold exactly the expected bare link before editing)

### HOUSE-41 · S · Incoming links to 12 from 02, 03, 05, 06, 08, 10 narrowed to their sections (found by CLOSE-M12)
- Status: `done` · Deps: CLOSE-M12 · needs: none
- Files touched: `modules/02-java-equality-immutability-records.md`, `modules/03-java-generics.md`, `modules/05-java-lambdas-streams-optional.md`, `modules/06-java-exceptions-strings-io.md`, `modules/08-jvm-memory-and-class-loading.md`, `modules/10-jvm-performance-and-troubleshooting.md` (link targets and link text only), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs and finding: as HOUSE-40 (same anchors).
  - → §1: 06 l.276 (`lock(); try … finally unlock()`).
  - → §2: 10 l.1341 (`LockSupport.park` under locks, latches and queues).
  - → §4: 10 l.1563, l.3634 (why cycles form, lock ordering).
  - → §5: 05 l.1570 ("atomics are 12").
  - → §6: 08 l.1161 (`VarHandle` memory-ordering modes; HOUSE-31 already sent its 11 link to 11 §8).
  - → §7: 02 l.1351 (lock striping by `hashCode`); 05 l.2770 (`LongAdder`s and an atomic minimum and maximum).
  - → §8: 03 l.2149; 05 l.614.
  - → §10: 05 l.2954 (draining a `BlockingQueue` with a timeout); 10 l.4250 ("12 owns the queues").
  - Unchanged: 02 Connections l.2712, 03 Connections l.2419, 05 l.314, l.1093, Connections l.3281, 06 Connections l.3180, 10 header l.5, Connections l.5241.
- Acceptance: as HOUSE-40, for these files.
- Done by: S20261227-1201-claudecode-cloud (main session, by script from the listed lines; each line checked to hold exactly the expected bare link before editing)

### HOUSE-42 · S · Incoming links to 12 from 11 (lines up to 3000) narrowed to their sections (found by CLOSE-M12)
- Status: `done` · Deps: CLOSE-M12 · needs: none
- Files touched: `modules/11-concurrency-threads-and-jmm.md` (link targets and link text only, lines listed here), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs and finding: as HOUSE-40 (same anchors). l.1193 holds two links: (a) `ReentrantLock`, (b) `AtomicInteger` plus `compute`/`merge`.
  - → §1: l.1193 (a), l.1436, l.1452, l.1795, l.1796. → [Q12.01](12-concurrency-locks-atomics-collections.md#q12-01): l.1785 (which to choose).
  - → §2: l.531, l.1094, l.1990, l.1998.
  - → §4: l.1518, l.1765.
  - → §5: l.270, l.1460, l.2348, l.2374, l.2541.
  - → §6: l.2108, l.2307, l.2557.
  - → §7: l.1377, l.1762, l.2545. → [Q12.17](12-concurrency-locks-atomics-collections.md#q12-17): l.2562.
  - → §8: l.1180, l.1381, l.1675, l.1769, l.2932.
  - → §10: l.863. → §11: l.1921.
  - Unchanged (header, or spanning several sections): l.5, l.533, l.549, l.779, l.1130, l.1193 (b), l.1836, l.1864, l.2009, l.2086, l.2106, l.2364.
- Acceptance: as HOUSE-40, for lines 1–3000 of 11.
- Done by: S20261227-1201-claudecode-cloud (main session, by script from the listed lines; each line checked to hold exactly the expected bare link before editing)

### HOUSE-43 · S · Incoming links to 12 from 11 (lines after 3000) narrowed, one wrong target repointed (found by CLOSE-M12)
- Status: `done` · Deps: CLOSE-M12 · needs: none
- Files touched: as HOUSE-42 (lines listed here).
- Inputs and finding: as HOUSE-40. l.5991 holds two links: (a) timed, interruptible and fair acquisition, (b) `ArrayBlockingQueue`/`LinkedBlockingQueue`.
  - → §1: l.3988, l.4261, l.4832, l.5229, l.5991 (a). → [Q12.04](12-concurrency-locks-atomics-collections.md#q12-04): l.5997 (fair-lock throughput).
  - → §2: l.3940, l.4111. → §4: l.3299, l.3593, l.3808 (starvation on an unfair lock).
  - → §5: l.3287, l.4343, l.4436, l.4796, l.4827, l.5262, l.6309. → [Q12.13](12-concurrency-locks-atomics-collections.md#q12-13): l.4185.
  - → §7: l.4192, l.4862. → §8: l.4230, l.5264. → [Q12.20](12-concurrency-locks-atomics-collections.md#q12-20): l.3293.
  - → §9: l.4349. → §10: l.3285, l.3809, l.4601, l.5991 (b). → §11: l.3945.
  - Wrong target: l.6307 (`FutureTask`/`CompletableFuture` with `get(timeout)`) → [13](13-concurrency-executors-and-completablefuture.md).
  - Unchanged: l.4504, l.5225, l.6013, l.6303, Read next l.6688.
- Acceptance: as HOUSE-40, for lines after 3000 of 11.
- Done by: S20261227-1201-claudecode-cloud (main session, by script from the listed lines; each line checked to hold exactly the expected bare link before editing)

### REVIEW-M12 · L
- Status: `done` · Deps: CLOSE-M12 · needs: none
- Files touched: `_meta/reviews/REVIEW-M12.md` (new), `_meta/TASKS.md` (FIX-M12-nn tasks appended), `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: `modules/12-concurrency-locks-atomics-collections.md`, [M12](modules/M12.md), [QUALITY-BAR](QUALITY-BAR.md), STYLE-GUIDE; nothing else (RUN.md §4 independent review).
- Acceptance: run in a session different from every `Done by` session of M12's tasks, or delegated to fresh read-only subagents that receive only those four inputs and run no `mvn`; every QUALITY-BAR item judged with evidence; findings numbered with severity (BLOCKER, MAJOR, MINOR, NIT), each turned into a FIX task or rejected with a reason; `Done by` records the route.
- Done by: S20261227-1801-claudecode-cloud (six fresh read-only general-purpose subagents on sonnet, one per line range, in a session other than every M12 module-task `Done by`; the main session transcribed their verdicts into [REVIEW-M12](reviews/REVIEW-M12.md): CHANGES_REQUIRED, 16 BLOCKER · 20 MAJOR · 44 MINOR · 17 NIT → FIX-M12-01..07; finding 96 rejected with a reason)

### FIX-M12-01 · M · §1–§4 and Q12.03, Q12.08, Q12.10: AQS interrupt path, `StampedLock` outside AQS, `BLOCKED` vs `WAITING`, `@Transactional` callout, fair re-entry label, §3 stall (REVIEW-M12 findings 1–15, 60, 64, 65)
- Status: `done` · Deps: REVIEW-M12 · needs: none
- Files touched: `modules/12-concurrency-locks-atomics-collections.md` (§1–§4, Q12.03, Q12.08, Q12.10 only); if a claim gets a test or a lab test changes (findings 8, 9), `labs/concurrency/src/test/java/dev/interview/concurrency/m12/s01|s02/` (the file named in the LOG), `_meta/reviews/REVIEW-M12.md` (Resolutions), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: REVIEW-M12 findings 1–15, 60, 64, 65; AQS `acquire`, `ReentrantLock.FairSync`, `Condition` and `Object.hashCode` Javadoc; JDK 25 `/opt/jdk-25/lib/src.zip`.
- Acceptance: each finding is corrected as its Fix says (or better, with the reason logged), every changed claim has a basis tag (a lab test for any new behavioral claim), no new fact without a basis; Complete snippets re-copied byte-identical after any lab change; row 5 `check-links.mjs --planned` exits 0; row 6 row 12 flags none (rows 3 and 4 for `concurrency` too if Java changed).
- Done by: S20261227-1801-claudecode-cloud (main session)

### FIX-M12-02 · M · §5–§7 and Q12.16–Q12.18: `sumThenReset`, `@Contended` users, AArch64 acquire, ARM and x86 release-write claims, lab-claim narrowing (REVIEW-M12 findings 17–21, 23, 25–36, 57, 58, 61, 62, 66, 92, 93)
- Status: `done` · Deps: REVIEW-M12 · needs: none
- Files touched: `modules/12-concurrency-locks-atomics-collections.md` (§5–§7, Q12.16–Q12.18, Ex12.1 follow-up l.5856, and §8 l.2172 / §9 l.2456, l.2504–2505 for findings 21 and 31 only), `SOURCES.md` (12 block, new URLs); if assertions are added (findings 25, 26), `labs/concurrency/src/test/java/dev/interview/concurrency/m12/s06/`, `_meta/reviews/REVIEW-M12.md` (Resolutions), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: REVIEW-M12 findings 17–21, 23, 25–36, 57, 58, 61, 62, 66, 92, 93; `LongAdder`, `Striped64`, `@Contended` uses in `java.base`; jdk8u `LongAdder`; HotSpot jdk-25-ga `aarch64.ad`, `x86_64.ad`, `barrierSetC2.cpp`; JDK 25 `/opt/jdk-25/lib/src.zip`.
- Acceptance: each finding is corrected as its Fix says (or better, with the reason logged), every changed claim has a basis tag (a lab test for any new behavioral claim), no new fact without a basis; Complete snippets re-copied byte-identical after any lab change; row 5 `check-links.mjs --planned` exits 0; row 6 row 12 flags none (rows 3 and 4 for `concurrency` too if Java changed).
- Done by: S20261227-1801-claudecode-cloud (main session)

### FIX-M12-03 · M · §8, §9 and Q12.19–Q12.24: treeify at the 9th node, §8 Security item, `merge` recursion, reentrant-lock CME, COW scenario numbers (REVIEW-M12 findings 16, 22, 24, 37, 59, 63, 70, 73, 80 first half, 82, 84, 94)
- Status: `done` · Deps: REVIEW-M12 · needs: none
- Files touched: `modules/12-concurrency-locks-atomics-collections.md` (§8, §9, Q12.19–Q12.24 only), `labs/concurrency/src/test/java/dev/interview/concurrency/m12/s08/RecursiveUpdateTest.java`, `labs/concurrency/src/test/java/dev/interview/concurrency/m12/s09/SynchronizedListTest.java` (one new test each), `_meta/reviews/REVIEW-M12.md` (Resolutions), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: REVIEW-M12 findings 16, 22, 24, 37, 59, 63, 70, 73, 80, 82, 84, 94; `ConcurrentHashMap` `putVal`, `merge`, `compute`, `addCount`; 04 l.510; JDK 25 `/opt/jdk-25/lib/src.zip`.
- Acceptance: each finding is corrected as its Fix says (or better, with the reason logged), every changed claim has a basis tag (a lab test for any new behavioral claim), no new fact without a basis; Complete snippets re-copied byte-identical after any lab change; row 5 `check-links.mjs --planned` exits 0; row 6 row 12 flags none.
- Done by: S20261227-1801-claudecode-cloud (main session)

### FIX-M12-04 · M · §10 labs and Q12.25–Q12.27: `LogShipper` survives a failing sink, `PoisonPillWorkers.finish` bounded, `LinkedBlockingQueue` two-lock claim, Q12.26 numbers, Q12.27 drain race (REVIEW-M12 findings 39, 40, 43, 44, 45, 54, 55, 56 first item, 71, 72, 75, 76, 78, 79, 83)
- Status: `done` · Deps: REVIEW-M12 · needs: none
- Files touched: `modules/12-concurrency-locks-atomics-collections.md` (§10, Q12.25–Q12.27 only), `labs/concurrency/src/main/java/dev/interview/concurrency/m12/s10/{LogShipper,PoisonPillWorkers}.java`, `labs/concurrency/src/test/java/dev/interview/concurrency/m12/s10/{LogShipperTest,PoisonPillWorkersTest}.java`, `_meta/reviews/REVIEW-M12.md` (Resolutions), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: REVIEW-M12 findings 39, 40, 43, 44, 45, 54, 55, 56, 71, 72, 75, 76, 78, 79, 83; `LinkedBlockingQueue`, `PriorityBlockingQueue`, `DelayQueue` source and Javadoc; JDK 25 `/opt/jdk-25/lib/src.zip`.
- Acceptance: each finding is corrected as its Fix says (or better, with the reason logged), every changed claim has a basis tag (a lab test for any new behavioral claim), no new fact without a basis; Complete snippets re-copied byte-identical after any lab change; row 5 `check-links.mjs --planned` exits 0; row 6 row 12 flags none; Standard checks rows 3 and 4 for `concurrency` exit 0 (Java changed); new tests: a sink that throws once leaves the shipper running; `finish` with a stuck consumer and a full queue returns `false` within its bound.
- Done by: S20261228-0001-claudecode-cloud (main session)

### FIX-M12-05 · M · §11, §12, Summary and Q12.28–Q12.30: contention-monitoring reset, sticky barrier break in `StagedTotals`, latch timeout, plan coverage of §12, Summary precision (REVIEW-M12 findings 38, 41, 42, 46–52, 56 second and third items, 74, 77, 80 second half, 81)
- Status: `done` · Deps: REVIEW-M12 · needs: none
- Files touched: `modules/12-concurrency-locks-atomics-collections.md` (§11, §12, Summary, Q12.28–Q12.30 only), `labs/concurrency/src/main/java/dev/interview/concurrency/m12/s12/ContentionSampler.java` (comment), `labs/concurrency/src/main/java/dev/interview/concurrency/m12/s11/StagedTotals.java`, `labs/concurrency/src/test/java/dev/interview/concurrency/m12/s11/StagedTotalsTest.java`, `_meta/reviews/REVIEW-M12.md` (Resolutions), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: REVIEW-M12 findings 38, 41, 42, 46–52, 56, 74, 77, 80, 81; `sun.management.ThreadImpl`, `ThreadMXBean`, `CyclicBarrier`, `CountDownLatch`, `Phaser` source and Javadoc; JDK 25 `/opt/jdk-25/lib/src.zip`.
- Acceptance: each finding is corrected as its Fix says (or better, with the reason logged), every changed claim has a basis tag (a lab test for any new behavioral claim), no new fact without a basis; Complete snippets re-copied byte-identical after any lab change; row 5 `check-links.mjs --planned` exits 0; row 6 row 12 flags none; Standard checks rows 3 and 4 for `concurrency` exit 0 (Java changed); `StagedTotalsTest` asserts a failing shard with one slow sibling throws well within the 2 s bound.
- Done by: S20261228-0001-claudecode-cloud (main session)

### FIX-M12-06 · M · Exercises: Ex12.4 `Pipeline` dead letter under interrupt, `shutdown` wakes waiting producers, `stop` hand-back; Ex12.3 `Memoizer` uniform failure; Ex12.1/12.2 test gaps (REVIEW-M12 findings 85–88, 95)
- Status: `done` · Deps: REVIEW-M12 · needs: none
- Files touched: `modules/12-concurrency-locks-atomics-collections.md` (Ex12.1–Ex12.4 only), `labs/concurrency/src/main/java/dev/interview/concurrency/m12/ex3/`, `labs/concurrency/src/main/java/dev/interview/concurrency/m12/ex4/`, `labs/concurrency/src/test/java/dev/interview/concurrency/m12/ex1|ex3|ex4/` (the files named in the LOG), `_meta/reviews/REVIEW-M12.md` (Resolutions), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: REVIEW-M12 findings 85–88, 95; `CompletableFuture.reportGet`, `Semaphore`, `ExecutorService.awaitTermination` source; JDK 25 `/opt/jdk-25/lib/src.zip`.
- Acceptance: each finding is corrected as its Fix says (or better, with the reason logged), every changed claim has a basis tag (a lab test for any new behavioral claim), no new fact without a basis; Complete snippets re-copied byte-identical after any lab change; row 5 `check-links.mjs --planned` exits 0; row 6 row 12 flags none; Standard checks rows 3 and 4 for `concurrency` exit 0 (Java changed); new tests: a `put`-based reporter under `shutdownNow` receives the item; a producer waiting for space is refused by `shutdown` while the consumer is still held; waiters of a `CancellationException`/`CompletionException` loader get the same `LoadException` cause as the loader's caller.
- Done by: S20261228-0001-claudecode-cloud (main session)

### FIX-M12-07 · M · Module-wide: bookkeeping text, repeated quotes, steps before answer code, short-answer length, Excerpt indentation (REVIEW-M12 findings 53, 67, 68, 69, 89, 90, 91, 97)
- Status: `done` · Deps: REVIEW-M12 · needs: none
- Files touched: `modules/12-concurrency-locks-atomics-collections.md` (only the lines the findings list), `_meta/reviews/REVIEW-M12.md` (Resolutions), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: REVIEW-M12 findings 53, 67, 68, 69, 89, 90, 91, 97; STYLE-GUIDE §7.3; JDK 25 `/opt/jdk-25/lib/src.zip`.
- Acceptance: each finding is corrected as its Fix says (or better, with the reason logged), every changed claim has a basis tag (a lab test for any new behavioral claim), no new fact without a basis; Complete snippets re-copied byte-identical after any lab change; row 5 `check-links.mjs --planned` exits 0; row 6 row 12 flags none; `grep -c 'STYLE-GUIDE\|M12 plan' modules/12-concurrency-locks-atomics-collections.md` → 0.
- Done by: S20261228-0001-claudecode-cloud (main session)

### HOUSE-44 · S · PROGRESS row 12 `closed` → `done` (after FIX-M12-01..07)
- Status: `done` · Deps: FIX-M12-01..07 · needs: none
- Files touched: `PROGRESS.md` (row 12, Last updated), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: REVIEW-M12 Resolutions (every finding resolved or rejected).
- Acceptance: row 12 reads `done`; row 5 `check-links.mjs --planned` exits 0.
- Done by: S20261228-0001-claudecode-cloud (main session)

### PLAN-M13 · M
- Status: `done` · Deps: G1 (ticked), REVIEW-M12 fixes done (FIX-M12-01..07, HOUSE-44) · needs: none
- Files touched: `_meta/modules/M13.md`, `modules/13-concurrency-executors-and-completablefuture.md` (skeleton with `<!-- TASK: <ID> -->` regions, STYLE-GUIDE §2.4), `labs/concurrency/src/test/java/dev/interview/concurrency/m13/smoke/**` (smoke test; the lab exists since PLAN-M11, no new dependency: Spring's task classes come from `spring-boot-starter-test` on the test class path), `_meta/TASKS.md` (append SEC, QB, EX, CLOSE, REVIEW tasks), `_meta/STATE.md`, `_meta/LOG.md`, `PROGRESS.md` (row 13 `writing`, through HOUSE-45)
- Inputs: RUN.md §9; SYLLABUS §1 row 13, §4 module 13 checklist (and the 05, 11, 12, 14, 16, 17, 19, 21, 42, 45 boundaries); STYLE-GUIDE; [QUALITY-BAR](QUALITY-BAR.md); ledger rows targeting 13; the `### Q` headings of modules 01 to 12 and 17; [M12](modules/M12.md) as the shape reference; every planned link into 13 from the existing modules.
- Acceptance: the RUN.md §9 outputs 1 to 4; breadth gate (every SYLLABUS 13 checkbox and every ledger row targeting 13 has a section, a question or a recorded reason); the skeleton has every heading and anchor; Standard checks rows 3 (no Docker needed), 4, 5, 6 pass for `concurrency`; SEC, QB, EX, CLOSE, REVIEW tasks appended with inputs, files, `needs:` and acceptance.
- Done by: S20261228-0601-claudecode-cloud (main session; smoke test `M13LabSmokeTest`, 4 tests, green 3 of 3 on the first write; Spring's task classes found on the lab's test class path, so no new dependency)

Appended by PLAN-M13 (S20261228-0601-claudecode-cloud). Plan: [M13](modules/M13.md). Shared rules for every task below: write only inside the task's own `<!-- TASK: <ID> -->` region(s) of `modules/13-concurrency-executors-and-completablefuture.md`, in one edit at the end (the marker lines go too, STYLE-GUIDE §2.4); lab paths are under `labs/concurrency/src/{main,test}/java/dev/interview/concurrency/m13/` (main and test mirror each other; Spring code lives in the test tree only, because Spring is on the lab's test class path only, M13 §1); `dev.interview.testsupport.*` (`ChildJvm`, `OutputCapture`, `InMemoryCompiler`), `dev.interview.concurrency.m11.support.ThreadStates` and `dev.interview.concurrency.m12.support.Threads` are read-only, and `m13.support.Pools` is created only by SEC-M13-01 and read-only afterwards; pool counts are made deterministic with latch-blocked tasks, threads in tests are coordinated with latches, barriers or `join`, never `Thread.sleep` for ordering, and every pool a test creates is shut down within a bound (M13 §1 "Nondeterminism"); timing claims are bounds only, never durations or speed ratios (STYLE-GUIDE §7.5; no JMH, no jcstress); invariant tests are kept only if green in 3 of 3 full runs; HotSpot-specific statements say "in HotSpot"; `SOURCES.md` under a "13 concurrency-executors-and-completablefuture" heading for every new URL; `VERSIONS.md` only to append a "Java concurrency JEPs" row for a JEP the section cites that is not there yet; `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md` for bookkeeping. No task needs Docker or vision. No new lab dependency. No length target (SYLLABUS §9 decision 21).

### SEC-M13-01 · M · §1 The `Executor` framework: submitting tasks instead of starting threads
- Status: `done` · Deps: PLAN-M13 · needs: none
- Files touched: `modules/13-concurrency-executors-and-completablefuture.md` (region `SEC-M13-01`), lab `m13/s01/**`, plus `labs/concurrency/src/test/java/dev/interview/concurrency/m13/support/Pools.java` (new, read-only afterwards), `VERSIONS.md` (only to append a "Java concurrency JEPs" row), `SOURCES.md`
- Inputs: [M13](modules/M13.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §1; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; for §1: the last 40 lines of 11 §2 and 11 §4, whose tools this module replaces; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources, linked as `jdk-25-ga` GitHub blob URLs; docs.oracle.com and openjdk.org (with `curl`) for the Java 25 Javadoc, JEPs and release notes.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M13 §2 linked, not re-taught; every named test exists and passes (invariant tests green in 3 of 3 runs before they are kept; no test asserts a duration, a speed ratio or one interleaving); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261228-1201-claudecode-cloud (main session, Claude Code cloud scheduled task; no subagent; 61 m13 tests, green 3 of 3 targeted runs and 2 of 2 full `concurrency` runs once HOUSE-39 had fixed the m12 helper flake)

### SEC-M13-02 · M · §2 `ExecutorService` lifecycle: shutdown, cancellation and the states of a `Future`
- Status: `done` · Deps: SEC-M13-01 (`m13.support.Pools`) · needs: none
- Files touched: `modules/13-concurrency-executors-and-completablefuture.md` (region `SEC-M13-02`), lab `m13/s02/**`, `VERSIONS.md` (only to append a "Java concurrency JEPs" row), `SOURCES.md`
- Inputs: [M13](modules/M13.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §2; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of §1; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources, linked as `jdk-25-ga` GitHub blob URLs; docs.oracle.com and openjdk.org (with `curl`) for the Java 25 Javadoc, JEPs and release notes.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M13 §2 linked, not re-taught; every named test exists and passes (invariant tests green in 3 of 3 runs before they are kept; no test asserts a duration, a speed ratio or one interleaving); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261228-1801-claudecode-cloud (main session, Claude Code cloud scheduled task; no subagent; 23 new m13 tests, green 3 of 3 targeted runs and 1 full `concurrency` run)

### SEC-M13-03 · M · §3 `ThreadPoolExecutor` inside: core threads, the work queue, the maximum and keep-alive
- Status: `done` · Deps: SEC-M13-01 (`m13.support.Pools`) · needs: none
- Files touched: `modules/13-concurrency-executors-and-completablefuture.md` (region `SEC-M13-03`), lab `m13/s03/**`, `VERSIONS.md` (only to append a "Java concurrency JEPs" row), `SOURCES.md`
- Inputs: [M13](modules/M13.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §3; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of §2; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources, linked as `jdk-25-ga` GitHub blob URLs; docs.oracle.com and openjdk.org (with `curl`) for the Java 25 Javadoc, JEPs and release notes.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M13 §2 linked, not re-taught; every named test exists and passes (invariant tests green in 3 of 3 runs before they are kept; no test asserts a duration, a speed ratio or one interleaving); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261229-0001-claudecode-cloud (main session)

### SEC-M13-04 · M · §4 Rejection policies, unbounded queues and back-pressure
- Status: `done` · Deps: SEC-M13-01 (`m13.support.Pools`) · needs: none
- Files touched: `modules/13-concurrency-executors-and-completablefuture.md` (region `SEC-M13-04`), lab `m13/s04/**`, `VERSIONS.md` (only to append a "Java concurrency JEPs" row), `SOURCES.md`
- Inputs: [M13](modules/M13.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §4; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of §3; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources, linked as `jdk-25-ga` GitHub blob URLs; docs.oracle.com and openjdk.org (with `curl`) for the Java 25 Javadoc, JEPs and release notes.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M13 §2 linked, not re-taught; every named test exists and passes (invariant tests green in 3 of 3 runs before they are kept; no test asserts a duration, a speed ratio or one interleaving); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261229-0601-claudecode-cloud (main session)

### SEC-M13-05 · M · §5 Sizing pools: CPU-bound vs I/O-bound work, separate pools and what to measure
- Status: `done` · Deps: SEC-M13-01 (`m13.support.Pools`) · needs: none
- Files touched: `modules/13-concurrency-executors-and-completablefuture.md` (region `SEC-M13-05`), lab `m13/s05/**`, `VERSIONS.md` (only to append a "Java concurrency JEPs" row), `SOURCES.md`
- Inputs: [M13](modules/M13.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §5; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of §4; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources, linked as `jdk-25-ga` GitHub blob URLs; docs.oracle.com and openjdk.org (with `curl`) for the Java 25 Javadoc, JEPs and release notes.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M13 §2 linked, not re-taught; every named test exists and passes (invariant tests green in 3 of 3 runs before they are kept; no test asserts a duration, a speed ratio or one interleaving); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261229-1201-claudecode-cloud (main session, Claude Code cloud scheduled task; no subagent; 73 new m13 tests, green 3 of 3 targeted runs and 1 full `concurrency` run)

### SEC-M13-06 · M · §6 Scheduled executors: delays, fixed rate vs fixed delay, and `Timer`
- Status: `done` · Deps: SEC-M13-01 (`m13.support.Pools`) · needs: none
- Files touched: `modules/13-concurrency-executors-and-completablefuture.md` (region `SEC-M13-06`), lab `m13/s06/**`, `VERSIONS.md` (only to append a "Java concurrency JEPs" row), `SOURCES.md`
- Inputs: [M13](modules/M13.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §6; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of §5; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources, linked as `jdk-25-ga` GitHub blob URLs; docs.oracle.com and openjdk.org (with `curl`) for the Java 25 Javadoc, JEPs and release notes.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M13 §2 linked, not re-taught; every named test exists and passes (invariant tests green in 3 of 3 runs before they are kept; no test asserts a duration, a speed ratio or one interleaving); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261229-1801-claudecode-cloud (main session, Claude Code cloud scheduled task; no subagent; 97 new m13 tests, green 3 of 3 targeted runs and 1 full `concurrency` run)

### SEC-M13-07 · M · §7 `ForkJoinPool`: work stealing and the common pool
- Status: `done` · Deps: SEC-M13-01 (`m13.support.Pools`) · needs: none
- Files touched: `modules/13-concurrency-executors-and-completablefuture.md` (region `SEC-M13-07`), lab `m13/s07/**`, `VERSIONS.md` (only to append a "Java concurrency JEPs" row), `SOURCES.md`
- Inputs: [M13](modules/M13.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §7; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of §6; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources, linked as `jdk-25-ga` GitHub blob URLs; docs.oracle.com and openjdk.org (with `curl`) for the Java 25 Javadoc, JEPs and release notes.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M13 §2 linked, not re-taught; every named test exists and passes (invariant tests green in 3 of 3 runs before they are kept; no test asserts a duration, a speed ratio or one interleaving); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261230-0001-claudecode-cloud (main session)

### SEC-M13-08 · L · §8 `CompletableFuture`: building and composing asynchronous results
- Status: `done` · Deps: SEC-M13-01 (`m13.support.Pools`) · needs: none
- Files touched: `modules/13-concurrency-executors-and-completablefuture.md` (region `SEC-M13-08`), lab `m13/s08/**`, `VERSIONS.md` (only to append a "Java concurrency JEPs" row), `SOURCES.md`
- Inputs: [M13](modules/M13.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §8; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of §7; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources, linked as `jdk-25-ga` GitHub blob URLs; docs.oracle.com and openjdk.org (with `curl`) for the Java 25 Javadoc, JEPs and release notes.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M13 §2 linked, not re-taught; every named test exists and passes (invariant tests green in 3 of 3 runs before they are kept; no test asserts a duration, a speed ratio or one interleaving); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261230-0601-claudecode-cloud (cloud default model; writing and lab by the main session, no subagent)

### SEC-M13-09 · L · §9 `CompletableFuture`: exceptions, threads, timeouts and cancellation
- Status: `done` · Deps: SEC-M13-01 (`m13.support.Pools`) · needs: none
- Files touched: `modules/13-concurrency-executors-and-completablefuture.md` (region `SEC-M13-09`), lab `m13/s09/**`, `VERSIONS.md` (only to append a "Java concurrency JEPs" row), `SOURCES.md`
- Inputs: [M13](modules/M13.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §9; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of §8; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources, linked as `jdk-25-ga` GitHub blob URLs; docs.oracle.com and openjdk.org (with `curl`) for the Java 25 Javadoc, JEPs and release notes.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M13 §2 linked, not re-taught; every named test exists and passes (invariant tests green in 3 of 3 runs before they are kept; no test asserts a duration, a speed ratio or one interleaving); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261230-1201-claudecode-cloud (cloud default model; writing and lab by the main session, no subagent)

### SEC-M13-10 · L · §10 Spring `@Async` and `@Scheduled`: proxies, Boot's pools and their defaults
- Status: `done` · Deps: SEC-M13-01 (`m13.support.Pools`) · needs: none
- Files touched: `modules/13-concurrency-executors-and-completablefuture.md` (region `SEC-M13-10`), lab `m13/s10/**`, `VERSIONS.md` (only to append a "Java concurrency JEPs" row), `SOURCES.md`
- Inputs: [M13](modules/M13.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §10; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of §9; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources, linked as `jdk-25-ga` GitHub blob URLs; docs.oracle.com and openjdk.org (with `curl`) for the Java 25 Javadoc, JEPs and release notes; Spring Framework 7.0.10 and Spring Boot 4.1.2 reference documentation (docs.spring.io with `curl`) and tagged sources (`raw.githubusercontent.com/spring-projects/spring-framework/v7.0.10/…`, `…/spring-boot/v4.1.2/…`), or the jars in `~/.m2` read with `javap`.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M13 §2 linked, not re-taught; every named test exists and passes (invariant tests green in 3 of 3 runs before they are kept; no test asserts a duration, a speed ratio or one interleaving); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261230-1801-claudecode-cloud (cloud default model; writing and lab by the main session, no subagent)

### SEC-M13-11 · M · §11 Context propagation across thread pools: MDC, security context and traces
- Status: `done` · Deps: SEC-M13-01 (`m13.support.Pools`) · needs: none
- Files touched: `modules/13-concurrency-executors-and-completablefuture.md` (region `SEC-M13-11`), lab `m13/s11/**`, `VERSIONS.md` (only to append a "Java concurrency JEPs" row), `SOURCES.md`
- Inputs: [M13](modules/M13.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §11; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of §10; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources, linked as `jdk-25-ga` GitHub blob URLs; docs.oracle.com and openjdk.org (with `curl`) for the Java 25 Javadoc, JEPs and release notes; Spring Framework 7.0.10 and Spring Boot 4.1.2 reference documentation (docs.spring.io with `curl`) and tagged sources (`raw.githubusercontent.com/spring-projects/spring-framework/v7.0.10/…`, `…/spring-boot/v4.1.2/…`), or the jars in `~/.m2` read with `javap`; Spring Security 7 reference "Concurrency Support" and its tagged sources (Spring Security is not on the lab class path: Doc/Src claims only).
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M13 §2 linked, not re-taught; every named test exists and passes (invariant tests green in 3 of 3 runs before they are kept; no test asserts a duration, a speed ratio or one interleaving); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261231-0001-claudecode-cloud (cloud default model; writing and lab by the main session, no subagent)

### SEC-M13-12 · M · §12 Pool exhaustion, thread-starvation deadlock and slow downstreams: diagnosis and design rules
- Status: `done` · Deps: SEC-M13-01 (`m13.support.Pools`) · needs: none
- Files touched: `modules/13-concurrency-executors-and-completablefuture.md` (region `SEC-M13-12`), lab `m13/s12/**`, `VERSIONS.md` (only to append a "Java concurrency JEPs" row), `SOURCES.md`
- Inputs: [M13](modules/M13.md) §1 (lab design), §2 (boundaries and incoming promises), §3 (ledger rows homed in this section) and §4 entry §12; STYLE-GUIDE §2.2, §3, §4, §6, §7; [QUALITY-BAR](QUALITY-BAR.md) B, C; the last 40 lines of §11; [VERSIONS](../VERSIONS.md); `/opt/jdk-25/lib/src.zip` (or the macOS JDK's `lib/src.zip`) for JDK sources, linked as `jdk-25-ga` GitHub blob URLs; docs.oracle.com and openjdk.org (with `curl`) for the Java 25 Javadoc, JEPs and release notes.
- Acceptance: the §2.2 subsections in order (a skipped Failure modes only with the reason in the LOG line); every key claim of the plan entry verified by the named test or source, with basis tags, or dropped; claims marked "verify" settled or removed; required callouts present, placed just before Best practices, and each Production scenario callout describing an incident no question repeats; every Misconception with its origin; boundaries of M13 §2 linked, not re-taught; every named test exists and passes (invariant tests green in 3 of 3 runs before they are kept; no test asserts a duration, a speed ratio or one interleaving); links to the questions that drill the section; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261231-0601-claudecode-cloud (cloud default model; writing and lab by the main session, no subagent)

### QB-M13-01 · M · Q13.01–Q13.07
- Status: `done` · Deps: SEC-M13-01, SEC-M13-02, SEC-M13-03, SEC-M13-04 · needs: none
- Files touched: `modules/13-concurrency-executors-and-completablefuture.md` (region `QB-M13-01`), lab `m13/outputs/**` (one `Q13_mm` class per question in the range that M13 §5 gives one; tests appended to `m13/outputs/Q13OutputsTest`, created by the first QB task that needs it; Spring code for Q13.25 in the test tree), `SOURCES.md`
- Inputs: [M13](modules/M13.md) §3 (ledger rows and their Notes) and §5 (rows Q13.01–Q13.07); the sections the questions drill; STYLE-GUIDE §5, §7.4, §7.5; [QUALITY-BAR](QUALITY-BAR.md) D; the `### Q` headings of the linked modules (05, 06, 10, 11, 12, 17) so nothing is repeated.
- Acceptance: each question has Short answer → Full explanation → Code (optional) → Follow-ups (≥ 2, answered) → Trap to avoid; Output short answers give the exact output or the permitted set plus 1–2 sentences of reasoning, each asserted by a `Q13.mm · …` test; `Production scenario` answers follow symptoms → ranked hypotheses → evidence → fix → prevention and name the concrete evidence; `<!-- ledger: … -->` lines list the rows of M13 §3 for each question, and the source errors in their Notes are corrected, not repeated; questions that cite section tests cite them, not re-prove them; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261231-1201-claudecode-cloud (cloud default model; writing and lab by the main session, no subagent)

### QB-M13-02 · M · Q13.08–Q13.15
- Status: `done` · Deps: SEC-M13-03, SEC-M13-04, SEC-M13-05, SEC-M13-06, SEC-M13-12 · needs: none
- Files touched: `modules/13-concurrency-executors-and-completablefuture.md` (region `QB-M13-02`), lab `m13/outputs/**` (one `Q13_mm` class per question in the range that M13 §5 gives one; tests appended to `m13/outputs/Q13OutputsTest`, created by the first QB task that needs it; Spring code for Q13.25 in the test tree), `SOURCES.md`
- Inputs: [M13](modules/M13.md) §3 (ledger rows and their Notes) and §5 (rows Q13.08–Q13.15); the sections the questions drill; STYLE-GUIDE §5, §7.4, §7.5; [QUALITY-BAR](QUALITY-BAR.md) D; the `### Q` headings of the linked modules (05, 06, 10, 11, 12, 17) so nothing is repeated.
- Acceptance: each question has Short answer → Full explanation → Code (optional) → Follow-ups (≥ 2, answered) → Trap to avoid; Output short answers give the exact output or the permitted set plus 1–2 sentences of reasoning, each asserted by a `Q13.mm · …` test; `Production scenario` answers follow symptoms → ranked hypotheses → evidence → fix → prevention and name the concrete evidence; `<!-- ledger: … -->` lines list the rows of M13 §3 for each question, and the source errors in their Notes are corrected, not repeated; questions that cite section tests cite them, not re-prove them; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20261231-1801-claudecode-cloud (cloud default model; writing and lab by the main session, no subagent)

### QB-M13-03 · M · Q13.16–Q13.22
- Status: `done` · Deps: SEC-M13-07, SEC-M13-08, SEC-M13-09 · needs: none
- Files touched: `modules/13-concurrency-executors-and-completablefuture.md` (region `QB-M13-03`), lab `m13/outputs/**` (one `Q13_mm` class per question in the range that M13 §5 gives one; tests appended to `m13/outputs/Q13OutputsTest`, created by the first QB task that needs it; Spring code for Q13.25 in the test tree), `SOURCES.md`
- Inputs: [M13](modules/M13.md) §3 (ledger rows and their Notes) and §5 (rows Q13.16–Q13.22); the sections the questions drill; STYLE-GUIDE §5, §7.4, §7.5; [QUALITY-BAR](QUALITY-BAR.md) D; the `### Q` headings of the linked modules (05, 06, 10, 11, 12, 17) so nothing is repeated.
- Acceptance: each question has Short answer → Full explanation → Code (optional) → Follow-ups (≥ 2, answered) → Trap to avoid; Output short answers give the exact output or the permitted set plus 1–2 sentences of reasoning, each asserted by a `Q13.mm · …` test; `Production scenario` answers follow symptoms → ranked hypotheses → evidence → fix → prevention and name the concrete evidence; `<!-- ledger: … -->` lines list the rows of M13 §3 for each question, and the source errors in their Notes are corrected, not repeated; questions that cite section tests cite them, not re-prove them; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20270101-0001-claudecode-cloud (cloud default model; writing and lab by the main session, no subagent)

### QB-M13-04 · M · Q13.23–Q13.28
- Status: `done` · Deps: SEC-M13-08, SEC-M13-09, SEC-M13-10, SEC-M13-11, SEC-M13-12 · needs: none
- Files touched: `modules/13-concurrency-executors-and-completablefuture.md` (region `QB-M13-04`), lab `m13/outputs/**` (one `Q13_mm` class per question in the range that M13 §5 gives one; tests appended to `m13/outputs/Q13OutputsTest`, created by the first QB task that needs it; Spring code for Q13.25 in the test tree), `SOURCES.md`
- Inputs: [M13](modules/M13.md) §3 (ledger rows and their Notes) and §5 (rows Q13.23–Q13.28); the sections the questions drill; STYLE-GUIDE §5, §7.4, §7.5; [QUALITY-BAR](QUALITY-BAR.md) D; the `### Q` headings of the linked modules (05, 06, 10, 11, 12, 17) so nothing is repeated.
- Acceptance: each question has Short answer → Full explanation → Code (optional) → Follow-ups (≥ 2, answered) → Trap to avoid; Output short answers give the exact output or the permitted set plus 1–2 sentences of reasoning, each asserted by a `Q13.mm · …` test; `Production scenario` answers follow symptoms → ranked hypotheses → evidence → fix → prevention and name the concrete evidence; `<!-- ledger: … -->` lines list the rows of M13 §3 for each question, and the source errors in their Notes are corrected, not repeated; questions that cite section tests cite them, not re-prove them; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20270101-0601-claudecode-cloud (cloud default model; writing and lab by the main session, no subagent)

### EX-M13-01 · M · Ex13.1 · A bounded, observable executor factory
- Status: `done` · Deps: SEC-M13-01, SEC-M13-03, SEC-M13-04, SEC-M13-05 · needs: none
- Files touched: `modules/13-concurrency-executors-and-completablefuture.md` (region `EX-M13-01`), lab `m13/ex1/**` (main solution and tests), `SOURCES.md`
- Inputs: [M13](modules/M13.md) §6 row Ex13.1 (acceptance criteria), §1 (lab design; route R1); STYLE-GUIDE §7.1, §8.1; [QUALITY-BAR](QUALITY-BAR.md) E; the sections it drills.
- Acceptance: Problem → Constraints → Acceptance criteria → 1–2 hints → Worked solution (approach → code → criterion-by-criterion account) → Alternative approach + Trade-offs → Interviewer follow-ups (2–4, answered) → Tests link; every criterion has at least one `Ex13.1 · (k) …` test and every such test belongs to a criterion; the solution follows STYLE-GUIDE §7.1 (low cyclomatic complexity, ≤ 4 injected dependencies, patterns over long classes); invariant tests green in 3 of 3 runs; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20270101-1201-claudecode-cloud (cloud default model; writing and lab by the main session, no subagent)

### EX-M13-02 · M · Ex13.2 · A product-page aggregator with parallel calls, timeouts and fallbacks
- Status: `done` · Deps: SEC-M13-05, SEC-M13-08, SEC-M13-09 · needs: none
- Files touched: `modules/13-concurrency-executors-and-completablefuture.md` (region `EX-M13-02`), lab `m13/ex2/**` (main solution and tests), `SOURCES.md`
- Inputs: [M13](modules/M13.md) §6 row Ex13.2 (acceptance criteria), §1 (lab design; route R1); STYLE-GUIDE §7.1, §8.1; [QUALITY-BAR](QUALITY-BAR.md) E; the sections it drills.
- Acceptance: Problem → Constraints → Acceptance criteria → 1–2 hints → Worked solution (approach → code → criterion-by-criterion account) → Alternative approach + Trade-offs → Interviewer follow-ups (2–4, answered) → Tests link; every criterion has at least one `Ex13.2 · (k) …` test and every such test belongs to a criterion; the solution follows STYLE-GUIDE §7.1 (low cyclomatic complexity, ≤ 4 injected dependencies, patterns over long classes); invariant tests green in 3 of 3 runs; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20270101-1801-claudecode-cloud (cloud default model; writing and lab by the main session, no subagent)

### EX-M13-03 · M · Ex13.3 · A bounded upload pipeline with retries and durable progress
- Status: `done` · Deps: SEC-M13-02, SEC-M13-04, SEC-M13-06 · needs: none
- Files touched: `modules/13-concurrency-executors-and-completablefuture.md` (region `EX-M13-03`), lab `m13/ex3/**` (main solution and tests), `SOURCES.md`
- Inputs: [M13](modules/M13.md) §6 row Ex13.3 (acceptance criteria), §1 (lab design; route R1); STYLE-GUIDE §7.1, §8.1; [QUALITY-BAR](QUALITY-BAR.md) E; the sections it drills.
- Acceptance: Problem → Constraints → Acceptance criteria → 1–2 hints → Worked solution (approach → code → criterion-by-criterion account) → Alternative approach + Trade-offs → Interviewer follow-ups (2–4, answered) → Tests link; every criterion has at least one `Ex13.3 · (k) …` test and every such test belongs to a criterion; the solution follows STYLE-GUIDE §7.1 (low cyclomatic complexity, ≤ 4 injected dependencies, patterns over long classes); invariant tests green in 3 of 3 runs; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20270102-0001-claudecode-cloud (cloud default model; writing and lab by the main session, no subagent)

### EX-M13-04 · M · Ex13.4 · `@Async` with a bounded executor, context propagation and error handling
- Status: `done` · Deps: SEC-M13-10, SEC-M13-11 · needs: none
- Files touched: `modules/13-concurrency-executors-and-completablefuture.md` (region `EX-M13-04`), lab `m13/ex4/**` (main solution and tests; the Spring configuration and beans in the test tree), `SOURCES.md`
- Inputs: [M13](modules/M13.md) §6 row Ex13.4 (acceptance criteria), §1 (lab design; route R3 Spring context in the test tree); STYLE-GUIDE §7.1, §8.1; [QUALITY-BAR](QUALITY-BAR.md) E; the sections it drills.
- Acceptance: Problem → Constraints → Acceptance criteria → 1–2 hints → Worked solution (approach → code → criterion-by-criterion account) → Alternative approach + Trade-offs → Interviewer follow-ups (2–4, answered) → Tests link; every criterion has at least one `Ex13.4 · (k) …` test and every such test belongs to a criterion; the solution follows STYLE-GUIDE §7.1 (low cyclomatic complexity, ≤ 4 injected dependencies, patterns over long classes); invariant tests green in 3 of 3 runs; Standard checks rows 3, 4, 5, 6 for `concurrency`.
- Done by: S20270102-0601-claudecode-cloud (cloud default model; writing and lab by the main session, no subagent)

### HOUSE-46 · S · §10, Q13.04 and Q13.25: Spring's default executor shutdown waits in the lifecycle stop phase (found by EX-M13-04)
- Status: `done` · Deps: EX-M13-04 · needs: none
- Files touched: `modules/13-concurrency-executors-and-completablefuture.md` (the sentences listed below only), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: Ex13.4's third source-backed detail ("Why a period alone is not a bound") and its fourth ("Why a dropped call would hang"); `ReportsAsyncTest.springDefaultsStrandTheQueuedCall`; spring-context 7.0.10 `ExecutorConfigurationSupport`, `ExecutorLifecycleDelegate`, `DefaultLifecycleProcessor`.
- Finding: §10 ("`ThreadPoolTaskExecutor` around `ThreadPoolExecutor`": "By default that shutdown does not wait: it calls `shutdownNow()`"), its Failure-mode bullets "The unbounded queue hides overload" (default shutdown is `shutdownNow`) and "Shutdown cuts work in half", the best practice on `shutdown.await-termination`, Q13.04's follow-up on a Spring executor bean ("without waiting") and Q13.25 step 4 describe the bean's `shutdown()` correctly but omit that, in an application context, Spring 6.1+ first pauses the executor as a `SmartLifecycle` and waits for running tasks up to the lifecycle phase timeout (10 s plain Spring, 30 s Boot `spring.lifecycle.timeout-per-shutdown-phase`; observed 10,010 ms on 2027-01-02), then calls `shutdownNow`; and that a queued `@Async` `CompletableFuture` call cancelled this way leaves the caller's future incomplete. Reword those sentences (link to [Exercise 13.4](../modules/13-concurrency-executors-and-completablefuture.md#ex13-4) for the mechanism); add no new claim beyond Ex13.4's verified ones.
- Acceptance: each listed sentence states the lifecycle wait and links Ex13.4 or cites the sources above; Standard checks rows 5 and 6 pass; no other text changes.
- Done by: S20270102-0601-claudecode-cloud (cloud default model; main session)

### CLOSE-M13 · M
- Status: `done` · Deps: every SEC, QB and EX task of M13, HOUSE-46 · needs: none
- Files touched: `modules/13-concurrency-executors-and-completablefuture.md` (the three `CLOSE-M13` regions: Summary, Check your understanding, Connections), `PROGRESS.md` (row 13), `_meta/sources/*.md` (status `written` for the primary rows listed in M13 §3), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: the whole module; [M13](modules/M13.md) §2, §3; STYLE-GUIDE §2.3, §9; [QUALITY-BAR](QUALITY-BAR.md) (all items).
- Acceptance: QUALITY-BAR F1–F4 and every other item checked with its command, one line per item in the LOG; `grep -c 'TASK:' modules/13-concurrency-executors-and-completablefuture.md` prints 0; every ledger row of M13 §3 whose primary target is 13 is `written` with its question, section or exercise (secondary rows untouched); every incoming promise listed in M13 §2 lands on a section or question of 13 that answers it, and HOUSE tasks are queued to narrow those links to their sections (they all target the whole module file today, as the links into 12 did before HOUSE-40..43); the SOURCES.md 13 block holds every URL of the module; Standard checks row 8 (full build, `-DexcludedGroups=docker` if Docker is absent) plus rows 4, 5, 6; module-stats row 13 has no flag.
- Done by: S20270102-1201-claudecode-cloud (main session; incoming-link mapping by one fresh read-only general-purpose subagent, spot-checked by the main session on 5 lines)

### HOUSE-47 · S · Incoming links to 13 from 04, 05, 07, 08, 10 narrowed to their sections (found by CLOSE-M13)
- Status: `done` · Deps: CLOSE-M13 · needs: none
- Files touched: `modules/04-java-collections-internals.md`, `modules/05-java-lambdas-streams-optional.md`, `modules/07-java-modern-language-features.md`, `modules/08-jvm-memory-and-class-loading.md`, `modules/10-jvm-performance-and-troubleshooting.md` (link targets and link text only, at the lines listed below), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: [M13](modules/M13.md) §2 "Incoming promises"; the 13 section headings; the lines below (line numbers as of 2027-01-02; find each by its words if they moved). Re-read each target section before changing a link: the mapping was made by a read-only subagent of CLOSE-M13 and spot-checked (5 lines), not proven line by line.
- Finding: every in-text link into 13 targets the module file without an anchor (100 links on 99 lines in 04, 05, 06, 07, 08, 10, 11, 12; 90 of the form `[13](13-concurrency-executors-and-completablefuture.md)`, 10 header/Read next/Connections links with the module title). Section anchors (module `13-concurrency-executors-and-completablefuture.md`): §1 `#1-the-executor-framework-submitting-tasks-instead-of-starting-threads`, §2 `#2-executorservice-lifecycle-shutdown-cancellation-and-the-states-of-a-future`, §3 `#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive`, §4 `#4-rejection-policies-unbounded-queues-and-back-pressure`, §5 `#5-sizing-pools-cpu-bound-vs-io-bound-work-separate-pools-and-what-to-measure`, §6 `#6-scheduled-executors-delays-fixed-rate-vs-fixed-delay-and-timer`, §7 `#7-forkjoinpool-work-stealing-and-the-common-pool`, §8 `#8-completablefuture-building-and-composing-asynchronous-results`, §9 `#9-completablefuture-exceptions-threads-timeouts-and-cancellation`, §10 `#10-spring-async-and-scheduled-proxies-boots-pools-and-their-defaults`, §11 `#11-context-propagation-across-thread-pools-mdc-security-context-and-traces`, §12 `#12-pool-exhaustion-thread-starvation-deadlock-and-slow-downstreams-diagnosis-and-design-rules`; questions `#q13-NN`. Link text: `13 § N` (with a space) in 04, 05, 08, 10; `13 §N` in 07 (the file's own style); `Q13.NN` for questions.
  - 04: l.1201 → §7 (`Arrays.parallelSort` on the common pool).
  - 05: l.1040, l.1048, l.2207 → §7; l.2262 → §5.
  - 07: l.1278, l.3092 → §8; l.1476 → §9.
  - 08: l.149 → §5 (the memory side of more threads); l.2546 → §1 (thread factories; 13 has no context-class-loader text, so the link must not promise one).
  - 10: l.1782, l.1789, l.1799 → §1; l.2150, l.2296, l.2610, l.3915, l.4214, l.4259 → Q13.11; l.2388 → §7; l.2534, l.2542 → §5; l.2616, l.3700 → §12.
  - Unchanged (module-level by design): 05 l.3280 (Read next); 06 l.618 (spans §1–§5 and §9), l.3180 (Connections); 07 l.4371 (Connections); 08 l.4010 (Connections); 10 l.5 (header), l.5241 (Connections).
- Acceptance: each listed link targets its anchor; the remaining bare `13-concurrency-executors-and-completablefuture.md)` links in these files are only the unchanged lines; `node java-backend-guide/labs/tools/check-links.mjs --planned java-backend-guide` exits 0.
- Done by: S20270102-1201-claudecode-cloud (main session, by script from the listed lines; each line checked to hold exactly the expected bare link before editing)

### HOUSE-48 · S · Incoming links to 13 from 11 narrowed to their sections (found by CLOSE-M13)
- Status: `done` · Deps: CLOSE-M13 · needs: none
- Files touched: `modules/11-concurrency-threads-and-jmm.md` (link targets and link text only, at the lines listed below), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: as HOUSE-47 (anchors and finding there). Link text `13 § N`, `Q13.NN`.
  - → §1: l.207, l.240, l.333, l.458, l.774, l.2086 (the happens-before of submission, §1 "Memory consistency"), l.3599, l.3693 (the **first** of the two links on that line: "executors for bounded pools and lifecycle"; replace by position).
  - → §2: l.264, l.447, l.887, l.1108, l.2554, l.3945, l.4112, l.6307.
  - → §3: l.2968, l.3004, l.3660. → §4: l.3504. → §5: l.111, l.787, l.3808, l.5231. → §6: l.779.
  - → §8: l.3693 (the **second** link: "`CompletableFuture` for composing results without blocking"). → §9: l.6596. → §10: l.6595. → §11: l.3014, l.3211, l.3220.
  - → Q13.11: l.199, l.442. → §2: l.3987 (the subagent proposed Q13.05; the sentence says "pools are 13's subject", so the section fits the wording).
  - Unchanged (module-level): l.5 (header), l.252 (spans §2, §8, §9), l.5585 (spans §1–§3), l.6689 (Connections).
- Acceptance: as HOUSE-47, for 11 (only the four unchanged lines keep a bare link).
- Done by: S20270102-1201-claudecode-cloud (main session, by script from the listed lines; each line checked to hold exactly the expected bare link before editing)

### HOUSE-49 · S · Incoming links to 13 from 12 narrowed to their sections, two partial promises reworded (found by CLOSE-M13)
- Status: `done` · Deps: CLOSE-M13 · needs: none
- Files touched: `modules/12-concurrency-locks-atomics-collections.md` (link targets and link text only, at the lines listed below, plus the two rewordings named here), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: as HOUSE-47 (anchors and finding there). Link text `13 §N` (the file's own style), `Q13.NN`.
  - → §2: l.5327. → §3: l.2557, l.2890. → §4: l.2617, l.2900, l.5337, l.6998. → §5: l.1024, l.4519, l.5251. → §6: l.2870, l.2895.
  - → §7: l.2092. → §8: l.2986, l.3224, l.3231, l.3244, l.3256, l.5418. → §12: l.1016, l.1195, l.4413, l.6530. → Q13.15: l.5253.
  - Partial promises (13 covers back-pressure in pools only): l.2620 ("Back-pressure across services and in pools is 13's") → say that back-pressure in a pool is 13 §4's and across services [40](40-distributed-systems-fundamentals.md)'s; l.5311 (back-pressure vs rate limiting, in pools and across services) → the in-pool half to Q13.10, the across-services half to 40. No new fact.
  - Unchanged (module-level): l.5 (header), l.1205 (futures in general), l.6291 (spans §8, §9), l.6578 (generic), l.7091 (Read next).
- Acceptance: as HOUSE-47, for 12 (only the five unchanged lines keep a bare link).
- Done by: S20270102-1201-claudecode-cloud (main session, by script from the listed lines; each line checked to hold exactly the expected bare link before editing)

### HOUSE-50 · S · Header "Short on time" of 13 brought to QUALITY-BAR A3 (found by CLOSE-M13)
- Status: `done` · Deps: CLOSE-M13 · needs: none
- Files touched: `modules/13-concurrency-executors-and-completablefuture.md` (the header's "Short on time" line only), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: QUALITY-BAR A3; the 13 Contents and question headings; 12's header line as the format model.
- Finding: the line lists six section links (§1, §3, §8, §9, §10, §12), no question IDs and no Summary link; A3 asks for 2–4 section links, 3–6 question IDs covering the most-asked material, ending with the Summary link.
- Acceptance: 2–4 section links, 3–6 `Q13.NN` links, ending with `the [Summary](#summary)` in 12's format; no other text changed; `node java-backend-guide/labs/tools/check-links.mjs --planned java-backend-guide` exits 0.
- Done by: S20270102-1201-claudecode-cloud (main session)

### REVIEW-M13 · L
- Status: `todo` · Deps: CLOSE-M13, HOUSE-47, HOUSE-48, HOUSE-49, HOUSE-50 · needs: none
- Files touched: `_meta/reviews/REVIEW-M13.md` (new), `_meta/TASKS.md` (FIX-M13-nn tasks appended), `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: `modules/13-concurrency-executors-and-completablefuture.md`, [M13](modules/M13.md), [QUALITY-BAR](QUALITY-BAR.md), STYLE-GUIDE; nothing else (RUN.md §4 independent review).
- Acceptance: run in a session different from every `Done by` session of M13's tasks, or delegated to fresh read-only subagents that receive only those four inputs and run no `mvn`; every QUALITY-BAR item judged with evidence; findings numbered with severity (BLOCKER, MAJOR, MINOR, NIT), each turned into a FIX task or rejected with a reason; `Done by` records the route.
- Done by: 

## Phase D: source removal tasks (RUN.md §10.2, gate G2)

Depends on gate G2 (Jorge ticks it only while no other guide session is running) and on every ledger row of the source being `written` in a CLOSEd module, `duplicate-of`, or "no interview content". 0 MOVE tasks needed because 0 chunks were unreadable. Steps per RUN.md §10.2: (1) write entries in `SOURCE-MAP.md`, (2) search repository for references, (3) rewrite references to new module anchors, (4) remove source file (`rm` if tracked).

### DELETE-core-java-240 · S
- Status: `blocked` · Deps: all modules with `core-java-240` rows CLOSEd · needs: none · gate: G2
- Files touched: `_meta/sources/SOURCE-MAP.md`, `_meta/sources/core-java-240.md`, `../240-core-java-questions.pdf` (rm), `PROGRESS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: `_meta/sources/core-java-240.md`, `_meta/sources/INVENTORY.md`
- Acceptance: all ledger rows written/duplicate/no-content; SOURCE-MAP entries written; references in repo rewritten and logged; `240-core-java-questions.pdf` removed with `rm`; check-links exits 0.

### DELETE-architect-answers-pdf · S
- Status: `blocked` · Deps: all modules with `architect-answers-pdf` rows CLOSEd · needs: none · gate: G2
- Files touched: `_meta/sources/SOURCE-MAP.md`, `_meta/sources/architect-answers-pdf.md`, `../Architect interview answers.pdf` (rm), `PROGRESS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: `_meta/sources/architect-answers-pdf.md`, `_meta/sources/INVENTORY.md`
- Acceptance: all ledger rows written/duplicate/no-content; SOURCE-MAP entries written; references in repo rewritten and logged; `Architect interview answers.pdf` removed with `rm`; check-links exits 0.

### DELETE-core-java-pdf · S
- Status: `blocked` · Deps: all modules with `core-java-pdf` rows CLOSEd · needs: none · gate: G2
- Files touched: `_meta/sources/SOURCE-MAP.md`, `_meta/sources/core-java-pdf.md`, `../Core Java.pdf` (rm), `PROGRESS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: `_meta/sources/core-java-pdf.md`, `_meta/sources/INVENTORY.md`
- Acceptance: all ledger rows written/duplicate/no-content; SOURCE-MAP entries written; references in repo rewritten and logged; `Core Java.pdf` removed with `rm`; check-links exits 0.

### DELETE-microservices-pdf · S
- Status: `blocked` · Deps: all modules with `microservices-pdf` rows CLOSEd · needs: none · gate: G2
- Files touched: `_meta/sources/SOURCE-MAP.md`, `_meta/sources/microservices-pdf.md`, `../Microservice Architecture.pdf` (rm), `PROGRESS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: `_meta/sources/microservices-pdf.md`, `_meta/sources/INVENTORY.md`
- Acceptance: all ledger rows written/duplicate/no-content; SOURCE-MAP entries written; references in repo rewritten and logged; `Microservice Architecture.pdf` removed with `rm`; check-links exits 0.

### DELETE-spring-data-jpa-pdf · S
- Status: `blocked` · Deps: all modules with `spring-data-jpa-pdf` rows CLOSEd · needs: none · gate: G2
- Files touched: `_meta/sources/SOURCE-MAP.md`, `_meta/sources/spring-data-jpa-pdf.md`, `../SPRING DATA JPA Complete Interview Preparation Guide.pdf` (rm), `PROGRESS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: `_meta/sources/spring-data-jpa-pdf.md`, `_meta/sources/INVENTORY.md`
- Acceptance: all ledger rows written/duplicate/no-content; SOURCE-MAP entries written; references in repo rewritten and logged; `SPRING DATA JPA Complete Interview Preparation Guide.pdf` removed with `rm`; check-links exits 0.

### DELETE-spring-pdf · S
- Status: `blocked` · Deps: all modules with `spring-pdf` rows CLOSEd · needs: none · gate: G2
- Files touched: `_meta/sources/SOURCE-MAP.md`, `_meta/sources/spring-pdf.md`, `../Spring.pdf` (rm), `PROGRESS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: `_meta/sources/spring-pdf.md`, `_meta/sources/INVENTORY.md`
- Acceptance: all ledger rows written/duplicate/no-content; SOURCE-MAP entries written; references in repo rewritten and logged; `Spring.pdf` removed with `rm`; check-links exits 0.

### DELETE-system-design-pdf · S
- Status: `blocked` · Deps: all modules with `system-design-pdf` rows CLOSEd · needs: none · gate: G2
- Files touched: `_meta/sources/SOURCE-MAP.md`, `_meta/sources/system-design-pdf.md`, `../System Design Crash Course - Substack.pdf` (rm), `PROGRESS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: `_meta/sources/system-design-pdf.md`, `_meta/sources/INVENTORY.md`
- Acceptance: all ledger rows written/duplicate/no-content; SOURCE-MAP entries written; references in repo rewritten and logged; `System Design Crash Course - Substack.pdf` removed with `rm`; check-links exits 0.

### DELETE-architect-md · S
- Status: `blocked` · Deps: all modules with `architect-md` rows CLOSEd · needs: none · gate: G2
- Files touched: `_meta/sources/SOURCE-MAP.md`, `_meta/sources/architect-md.md`, `../Architect-Level Production & Architect.md` (rm), `PROGRESS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: `_meta/sources/architect-md.md`, `_meta/sources/INVENTORY.md`
- Acceptance: all ledger rows written/duplicate/no-content; SOURCE-MAP entries written; references in repo rewritten and logged; `Architect-Level Production & Architect.md` removed with `rm`; check-links exits 0.

### DELETE-data-storage-md · S
- Status: `blocked` · Deps: all modules with `data-storage-md` rows CLOSEd · needs: none · gate: G2
- Files touched: `_meta/sources/SOURCE-MAP.md`, `_meta/sources/data-storage-md.md`, `../Backend Interview Study Guide - Data storage, behavioral & concurrency.md` (rm), `PROGRESS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: `_meta/sources/data-storage-md.md`, `_meta/sources/INVENTORY.md`
- Acceptance: all ledger rows written/duplicate/no-content; SOURCE-MAP entries written; references in repo rewritten and logged; `Backend Interview Study Guide - Data storage, behavioral & concurrency.md` removed with `rm`; check-links exits 0.

### DELETE-security-jpa-md · S
- Status: `blocked` · Deps: all modules with `security-jpa-md` rows CLOSEd · needs: none · gate: G2
- Files touched: `_meta/sources/SOURCE-MAP.md`, `_meta/sources/security-jpa-md.md`, `../Backend Study Guide - Security, JPA, Design Patterns & Spring.md` (rm), `PROGRESS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: `_meta/sources/security-jpa-md.md`, `_meta/sources/INVENTORY.md`
- Acceptance: all ledger rows written/duplicate/no-content; SOURCE-MAP entries written; references in repo rewritten and logged; `Backend Study Guide - Security, JPA, Design Patterns & Spring.md` removed with `rm`; check-links exits 0.

### DELETE-honeywell-optum-md · S
- Status: `blocked` · Deps: all modules with `honeywell-optum-md` rows CLOSEd · needs: none · gate: G2
- Files touched: `_meta/sources/SOURCE-MAP.md`, `_meta/sources/honeywell-optum-md.md`, `../Java Backend Interview Guide - Honeywell, Optum & Production Scenarios.md` (rm), `PROGRESS.md`, `_meta/STATE.md`, `_meta/LOG.md`
- Inputs: `_meta/sources/honeywell-optum-md.md`, `_meta/sources/INVENTORY.md`
- Acceptance: all ledger rows written/duplicate/no-content; SOURCE-MAP entries written; references in repo rewritten and logged; `Java Backend Interview Guide - Honeywell, Optum & Production Scenarios.md` removed with `rm`; check-links exits 0.

## Small-task pool (Small mode only, RUN.md §4.4)

Take an S task from here only when nothing in RUN.md §4 steps 1 to 3 fits. HOUSE-01 (Docker smoke tests) is above and is taken in queue order in any session whose Docker probe exits 0.

| ID | Size | Status | What |
|---|---|---|---|
| HOUSE-02 | S | done (S20261025-0757-claudecode, claude-opus-5-5) | Calibration upkeep (RUN.md §11): from the last two LOG session entries with the same RESETS, harness and model, compute the measured cost and add a raw-sample row and a measured row to [CALIBRATION](CALIBRATION.md). Files: `_meta/CALIBRATION.md`, `_meta/LOG.md`. Acceptance: row arithmetic shown; the borrowed row for that harness and model is marked superseded. |
| HOUSE-03 | S | done (S20261025-0744-claudecode, claude-opus-5-5) | Link re-check: run `node java-backend-guide/labs/tools/check-links.mjs java-backend-guide` (without `--planned`) and list every broken link whose target is not a planned file; fix those in guide files. Files: any guide Markdown outside `modules/`. Acceptance: remaining broken links are only planned files. |
| HOUSE-04 | S | done (S20261025-0744-claudecode, claude-opus-5-5) | Ledger hygiene (after at least 3 EXTRACTs are done): search all ledgers for duplicate dedup keys that lack `duplicate-of`, and for rows missing a column. Files: `_meta/sources/*.md`. Acceptance: no duplicate key without `duplicate-of`; every row has all columns. |
| HOUSE-05 | S | done (S20261025-0744-claudecode, claude-opus-5-5) | Refresh the PROGRESS.md sources row and the STATE counts from the ledgers (chunks extracted out of 47, sources consolidated out of 11). Files: `PROGRESS.md`, `_meta/STATE.md`. Acceptance: counts equal a recount from `_meta/sources/`. |
| HOUSE-06 | S | done (runs: Kafka, Hibernate, Micrometer and Resilience4j S20261029-0726-claudecode, claude-opus-5-5; JUnit, Mockito and Testcontainers; Flyway and Liquibase S20261029-0736-claudecode, claude-opus-5-5; final run gRPC, Spring gRPC, pgjdbc, Lettuce, MongoDB/Cassandra drivers and server, MapStruct, Gradle S20261029-0740-claudecode, claude-opus-5-5) | Replace UNVERIFIED support-policy cells in [VERSIONS](../VERSIONS.md) for one technology group per run (for example Hibernate and Spring Data; Kafka; Micrometer and Resilience4j; JUnit, Mockito, Testcontainers) with a value read from the project's own policy or release page, or keep UNVERIFIED and say why. Files: `VERSIONS.md`, `SOURCES.md`. Acceptance: each changed cell cites a URL and the date checked. |
| HOUSE-08 | S | done (S20261025-0744-claudecode, claude-opus-5-5) | Fix the Docker probe in Standard checks row 1: `perl -e 'alarm 20; exec @ARGV' docker info` exits 0 when `docker` is not on PATH (a failed `exec` falls through to exit 0). Use `perl -e 'alarm 20; exec @ARGV or exit 127' docker info`. Files: `_meta/TASKS.md`. Acceptance: with no `docker` on PATH the new probe exits non-zero. |
| HOUSE-07 | S | done (S20261029-0726-claudecode, claude-opus-5-5) | Keep STATE.md under 60 lines (RUN.md §2): fold resolved standing notes into LOG references. Files: `_meta/STATE.md`. Acceptance: `wc -l` under 60 and no open note lost. |
| HOUSE-09 | S | done (S20261120-0602-claudecode-cloud, claude-opus-5-5) | `LaunchProtocolTest` (M01 §1) asserted the exact output of a child JVM, and failed wherever `JAVA_TOOL_OPTIONS` or `_JAVA_OPTIONS` is set (the cloud container), because the JVM prints "Picked up …" lines. The test now removes `JAVA_TOOL_OPTIONS`, `_JAVA_OPTIONS` and `JDK_JAVA_OPTIONS` from the child's environment (SYLLABUS §9 decision 20). Files: `labs/java-language/src/test/java/dev/interview/javalanguage/m01/s01/LaunchProtocolTest.java`. Acceptance: row 3 full `java-language` passes with both variables set. |
| HOUSE-10 | S | done (S20261123-interactive-claudecode-cloud, claude-opus-5-5) | Jorge approved (2026-11-23) the §8 open questions of S20261122-1801: split `CommonPoolTest`'s caller check out of "M05 §8 · parallel work runs on the caller and common-pool workers" (which keeps only the permitted-set guarantee) into a new test "M05 §8 · in JDK 25 the calling thread runs part of the work", and record the approval in STATE so REVIEW-M05 does not flag the §8 implementation-behavior observations or its **Security:** item. Files: `labs/java-language/src/test/java/dev/interview/javalanguage/m05/s08/CommonPoolTest.java`, `_meta/STATE.md`. Acceptance: row 3 `java-language` passes; the new test name starts "M05 §8 · in JDK 25". |
| HOUSE-11 | S | done (S20261128-0602-claudecode-cloud, interactive follow-up) | Jorge decided (2026-11-28) that only features final in an LTS release are in scope, accepting the recommended reading: recorded as SYLLABUS §9 decision 22; 07 §1 map and timeline regrouped by LTS step, rows for string templates, structured concurrency and primitive patterns replaced by one status sentence, Java 25/26/27 primitive-pattern Version notes removed; 07 §6 retitled and replanned without primitive patterns; Q07.14 replaced by the LTS-step question; SYLLABUS §4 07 item 2 and 14 structured-concurrency item updated. Files: `SYLLABUS.md`, `modules/07-java-modern-language-features.md`, `_meta/modules/M07.md`, `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`. Acceptance: no `primitive patterns` teaching left in 07 outside the §1 specimen and status sentence; `check-links --planned` exit 0; row 6 for 07 no flag. |
| HOUSE-12 | S | done (S20261129-interactive-claudecode-cloud, follow-up to the open questions of S20261128-0602) | Jorge left both open questions to the session ("Haz lo que consideres mas coherente", 2026-11-29). (1) VERSIONS.md "Support policies": the "next LTS is not read from a source; do not assume" clause replaced by Oracle's roadmap statement (Java 29, September 2027, "subject to change"), re-read with `curl` on 2026-11-29, so VERSIONS.md agrees with 07 §1. (2) String templates keep `[Removed in Java 23]`: it is a STYLE-GUIDE §4.2 form and matches JEP 465 ("removed it from JDK 23"); no module change. Files: `VERSIONS.md`, `_meta/TASKS.md`, `_meta/LOG.md`. |
| HOUSE-13 | S | done (S20261203-0602-claudecode-cloud, interactive follow-up) | Jorge left both open questions of S20261203-0602 to the session ("Toma tú la decisión", 2026-12-03). (1) PROGRESS.md: rows 01–07 and 17 `closed` → `done` (each CLOSE, REVIEW and FIX task is `done` in TASKS), row 08 `planned` → `writing`, Phase A ticked. (2) `labs/jvm/` keeps its copied test helpers: recorded as SYLLABUS §9 decision 23. Files: `PROGRESS.md`, `SYLLABUS.md`, `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`. Acceptance: row 5 `check-links --planned` exit 0. |
| HOUSE-18 | S | done (S20261210-1801-claudecode-cloud) | PROGRESS.md row 09 `closed` → `done` (CLOSE-M09, REVIEW-M09 and FIX-M09-01..03 are `done` in TASKS), row 10 `planned` → `writing` (PLAN-M10 done), as HOUSE-13 and FIX-M08-02 did for earlier modules. Files: `PROGRESS.md`, `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`. Acceptance: row 5 `check-links --planned` exit 0. |
| HOUSE-19 | S | done (S20261211-0601-claudecode-cloud) | Remove the two marker lines `<!-- TASK: SEC-M10-01 -->` and `<!-- /TASK: SEC-M10-01 -->` that SEC-M10-01 left in `modules/10-jvm-performance-and-troubleshooting.md` (STYLE-GUIDE §2.4: a task replaces its region, marker lines included; QUALITY-BAR A6). Content unchanged. Files: `modules/10-jvm-performance-and-troubleshooting.md` (2 lines), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`. Acceptance: `grep -c 'TASK: SEC-M10-01'` on the module prints 0; row 5 `check-links --planned` exit 0. |
| HOUSE-24 | S | todo | `Q10OutputsTest.q10_15_hotMethodAndHotPath` (QB-M10-02) failed once in a targeted run with six CPU-bound processes on four CPUs (S20261215-0001): 13 CPU samples on `catalog-worker` against the test's floor of 30, because the workload runs for a fixed 1.2 s of wall-clock time and the starved thread got little CPU in it. Green in every unloaded run and in the full build. Make the run length depend on CPU time (for example run until the thread's `ThreadMXBean` CPU time reaches about 1 s, with a wall-clock cap) or derive the floor from the samples taken, keeping the invariants; check 10 Q10.15's text still matches. Files: `labs/jvm/src/test/java/dev/interview/jvm/m10/outputs/Q10OutputsTest.java` (that test and its helper only), `modules/10-jvm-performance-and-troubleshooting.md` (Q10.15, only if the run description changes), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`. Acceptance: targeted runs green 5 of 5, two of them with six CPU burners; one full row-3 build green; spotless (row 4). |
| HOUSE-25 | S | todo | `DevirtualizationTest.newReceiverClass_trapsAndRecompiles` (10 §2) failed again in a full `jvm` build after HOUSE-23 (S20261215-1801, first of two full builds; the second was green): `CallSiteProbe did not finish in 60 s` from `ChildJvm.run`, not the probe's own `IllegalStateException`. A hypothesis to check first: `ChildJvm` reads the child's pipe only after exit, and `-XX:+PrintInlining -XX:+PrintCompilation -Xlog:deoptimization=debug` over many batches may fill the pipe and block the child (09 §1 and 08 §5 moved such logs to files for that reason); otherwise the codelist waits take longer than the bound on a loaded machine. Fix the cause (for example log to a file in a `@TempDir`), keep the assertions. Files: `labs/jvm/src/test/java/dev/interview/jvm/m10/s02/DevirtualizationTest.java` (that test and its helper only), `labs/jvm/src/test/java/dev/interview/jvm/m10/s02/CallSiteProbe.java` if needed, 10 §2 only if what the test shows changes (FIX-style edit, logged), `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`. Acceptance: targeted runs green 5 of 5, two of them with CPU burners; one full row-3 build green; spotless (row 4). |
| HOUSE-28 | S | done (S20261216-1201-claudecode-cloud, claude-opus-5-5) | PROGRESS.md row 10 `closed` → `done` (CLOSE-M10, REVIEW-M10 and FIX-M10-01..04 are `done` in TASKS), as HOUSE-18 did for 09; the stale "Modules done: 0/55." line set to the count of `done` rows (11/55). Files: `PROGRESS.md`, `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`. Acceptance: row 5 `check-links --planned` exit 0. |
| HOUSE-29 | S | done (S20261216-1801-claudecode-cloud) | PROGRESS.md row 11 `planned` → `writing` (PLAN-M11 done), as HOUSE-18 did for row 10. Files: `PROGRESS.md`, `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`. Acceptance: row 5 `check-links --planned` exit 0. |
| HOUSE-32 | S | done (S20261222-0001-claudecode-cloud) | PROGRESS.md row 11 `closed` → `done` (CLOSE-M11, REVIEW-M11 and FIX-M11-01..08 are `done` in TASKS), as HOUSE-28 did for 10; "Modules done" 11/55 → 12/55. Files: `PROGRESS.md`, `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`. Acceptance: row 5 `check-links --planned` exit 0. |
| HOUSE-33 | S | done (S20261222-0001-claudecode-cloud, interactive follow-up) | Jorge's answer to the open question of S20261216-1801 ("Centraliza helpers y test", 2026-12-22): new Maven module `labs/test-support/` (`dev.interview.testsupport.{ChildJvm, InMemoryCompiler, OutputCapture, ClassFileView}`, the `jvm` lab's superset versions, header "Copy of …" lines dropped); the 8 per-lab copies deleted (java-language m01/m05/m06 `support`, jvm `support`, concurrency `support`); java-language, jvm, concurrency depend on it with `test` scope; imports rewritten in 168 test files; 2 module links (05 l.298, 07 l.1751) repointed; SYLLABUS §9 decision 24 (supersedes 23); Standard checks note; STATE standing notes; M11 §1 note. Acceptance: row 8 full build exit 0; snippet check of every module unchanged; row 5 exit 0. |
| HOUSE-34 | S | done (S20261222-0001-claudecode-cloud, interactive follow-up) | Verbatim Gustafson 1988 quotes in 11 §1 from the text Jorge supplied (hosts not allowed, his choice); `SpeedupTest.gustafsonSandiaCase`; SOURCES §11 entry without URL. Closes the Amdahl/Gustafson open question of S20261216-1801 for Gustafson; Amdahl's 1967 paper stays cited bibliographically only. Acceptance: row 3 (concurrency) exit 0; row 5 exit 0. |
| HOUSE-37 | S | done (S20261222-0601-claudecode-cloud) | PROGRESS.md row 12 `planned` → `writing` (PLAN-M12 done), as HOUSE-29 did for row 11. Files: `PROGRESS.md`, `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`. Acceptance: row 5 `check-links --planned` exit 0. |
| HOUSE-38 | S | todo | `ConfigHolderTest.readersNeverSeeAMixedSnapshot` (Ex11.3 criterion 4) failed once in a full `concurrency` build (S20261223-0001, repetition 3 of 20, `snapshotsRead isPositive` at line 61; the rerun was green): the readers loop `while (reloading.get())`, so when the 2,000 reloads finish before a reader is scheduled it reads nothing. Make each reader read at least once (a `do`/`while`, or a `CountDownLatch` the reload loop waits on until every reader has read one snapshot), keeping the invariant unchanged; no `Thread.sleep`. Files: `labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex3/ConfigHolderTest.java`, `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`. Acceptance: `-Dtest=ConfigHolderTest` green in 3 of 3 runs; Standard checks rows 3 and 4 for `concurrency`; the module 11 Ex11.3 snippets that quote the test (if any) still match. |
| HOUSE-39 | S | done (S20261228-1201-claudecode-cloud) | `LongAdderTest.accumulatorKeepsTheMaximum` failed once in a full `concurrency` build (S20261226-0001, repetition 13 of 20, 7 ms): `worker-3 is still alive after PT10S; it is TERMINATED`, from `m12.support.Threads.joinAll`. Cause, read in the sources: JDK 25 `Thread.join(Duration)` returns `true` at once when `threadState()` is `TERMINATED`, and HotSpot's `ensure_join` (javaThread.cpp) sets that status before it clears the `eetop` field that `isAlive()` reads, so the helper's `isAlive()` check right after `join` can see a thread that has already ended. Use `join`'s boolean result instead (`if (!thread.join(Duration.ofNanos(Math.max(0, left)))) throw …`, as `m12/outputs/Q12_22.finished` now does), keeping the message. The same `join(Duration)`-then-`isAlive()` pattern is in `m12/s08/HashMapRaceProbe.joined` and possibly in other files that `grep -rln 'join(Duration' labs/` lists (m11 tests, `m12/s01/BargingProbe`, `m11/outputs/Q11_21`, `m12/s10/PoisonPillWorkers`, `m12/s11/StagedTotals`, jvm `m08/s04/InitializationProcedureTest`): check each and fix those that test `isAlive()` or `getState()` after a timed join; module Excerpts that quote a changed file must be updated in the same task. Files: those lab files, any module snippet that quotes them, `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`. Acceptance: row 3 for `concurrency` (and `jvm` if a jvm file changed) exit 0; row 4; row 5; snippet-versus-file check for every changed Excerpt. |
| HOUSE-45 | S | done (S20261228-0601-claudecode-cloud) | PROGRESS.md row 13 `planned` → `writing` (PLAN-M13 done), as HOUSE-37 did for row 12. Files: `PROGRESS.md`, `_meta/TASKS.md`, `_meta/STATE.md`, `_meta/LOG.md`. Acceptance: row 5 `check-links --planned` exit 0. |
