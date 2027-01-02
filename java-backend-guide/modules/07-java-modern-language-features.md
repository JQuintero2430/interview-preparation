# 07. Modern language features: Java 8 to 25

> **What this covers:** what changed in the Java language and platform from Java 8 to Java 25, limited to features that are final in an LTS release, and how to use it: the release model and preview features, `var` and `switch` expressions, sealed types, pattern matching for `instanceof` and `switch` with records, the language additions of Java 25, and the module system. Then the library changes an interviewer expects (`HttpClient` above all), date and time with `java.time` against the legacy `Date` and `Calendar`, and how to migrate a service from Java 8 to 25.
> **Prerequisites:** [02. Equality, immutability and records § 6. Records](02-java-equality-immutability-records.md#6-records), [05. Lambdas, streams and Optional § 1. Functional interfaces and lambda expressions](05-java-lambdas-streams-optional.md#1-functional-interfaces-and-lambda-expressions), [01. OOP fundamentals § 12. Enums](01-java-oop-fundamentals.md#12-enums)
> **Leads to:** [08. JVM memory and class loading](08-jvm-memory-and-class-loading.md), [14. Virtual threads](14-concurrency-virtual-threads.md), [20. Spring Boot auto-configuration and configuration](20-spring-boot-autoconfiguration-and-config.md)
> **Applies to:** Java 25
> **Study time:** ~6 hours reading + ~3 hours exercises
> **Short on time:** [3. Sealed classes and interfaces](#3-sealed-classes-and-interfaces), [5. Pattern matching for `switch`: guards, dominance, `null` and exhaustiveness](#5-pattern-matching-for-switch-guards-dominance-null-and-exhaustiveness), [7. The module system (JPMS)](#7-the-module-system-jpms), [9. Date and time: from `Date` and `Calendar` to `java.time`](#9-date-and-time-from-date-and-calendar-to-javatime); questions [Q07.01](#q07-01), [Q07.08](#q07-08), [Q07.12](#q07-12), [Q07.17](#q07-17), [Q07.23](#q07-23), [Q07.26](#q07-26); then [Summary](#summary).
> **Labs:** [`labs/java-language/`](../labs/java-language/), package `dev.interview.javalanguage.m07`. Run: `JAVA_HOME=$(/usr/libexec/java_home -v 25) mvn -q -f java-backend-guide/labs/pom.xml -pl java-language -am verify`. Needs Docker: no.

## Contents

1. [The release model: cadence, LTS and preview features](#1-the-release-model-cadence-lts-and-preview-features)
2. [`var` and `switch` expressions](#2-var-and-switch-expressions)
3. [Sealed classes and interfaces](#3-sealed-classes-and-interfaces)
4. [Pattern matching: `instanceof`, record patterns and unnamed patterns](#4-pattern-matching-instanceof-record-patterns-and-unnamed-patterns)
5. [Pattern matching for `switch`: guards, dominance, `null` and exhaustiveness](#5-pattern-matching-for-switch-guards-dominance-null-and-exhaustiveness)
6. [Java 25 language additions: module import declarations](#6-java-25-language-additions-module-import-declarations)
7. [The module system (JPMS)](#7-the-module-system-jpms)
8. [`HttpClient` and the library changes worth knowing](#8-httpclient-and-the-library-changes-worth-knowing)
9. [Date and time: from `Date` and `Calendar` to `java.time`](#9-date-and-time-from-date-and-calendar-to-javatime)
10. [Migration paths from Java 8 to 25](#10-migration-paths-from-java-8-to-25)
- [Summary](#summary)
- [Question bank](#question-bank)
- [Hands-on exercises](#hands-on-exercises)
- [Check your understanding](#check-your-understanding)
- [Connections](#connections)

## 1. The release model: cadence, LTS and preview features
### The problem it solves

Two teams, two failures. The first team adopted string templates (`STR."Hello \{name}"`) [Removed in Java 23] in 2024. They were a preview feature in JDK 21 and again in JDK 22, so the team turned on `--enable-preview` in the build. Then the feature was withdrawn: the JEP that would have made it final says "we withdrew this feature and removed it from JDK 23" [Doc: JEP 430](https://openjdk.org/jeps/430) [Doc: JEP 459](https://openjdk.org/jeps/459) [Doc: JEP 465](https://openjdk.org/jeps/465). On JDK 23 their source no longer compiled, and their JDK 22 class files would not even load, because a class compiled with preview features runs only on the release that compiled it ([How it actually works](#how-it-actually-works)). The second team is still on Java 8 because "every new Java breaks something". They cannot use any language feature added after Java 8, and the distance to the current release grows every six months. Both teams misread the same thing: how Java releases work, what "LTS" promises, and what "preview" really means.

### Mental model

Think of the JDK as a train that leaves the station every six months whether or not a given feature is on board. A feature that is ready boards the next train; one that is not waits for a later one. Releases are time-based, not feature-based [Doc: JEP 3](https://openjdk.org/jeps/3) [Doc: JEP 322](https://openjdk.org/jeps/322). Some trains are also signed up for a long maintenance contract by the vendors who ship them: those are the LTS (long-term support) releases. The contract is between you and a vendor, not a property of the train. A **preview feature** is a finished carriage with a "do not couple permanently" tag: it is built to the final standard, but it can be changed or taken off at the next station, and a class file that uses it carries the tag for one specific train.

```mermaid
timeline
    title Language and platform features, by the first LTS release that has them final
    8 LTS : lambdas : java.time
    11 LTS : module system : var : HttpClient
    17 LTS : switch expressions : text blocks : records : instanceof patterns : sealed classes
    21 LTS : record patterns : switch patterns : sequenced collections : virtual threads
    25 LTS : unnamed variables and patterns : stream gatherers : module imports : compact source files : flexible constructor bodies : scoped values
```

What to notice: every language feature that became final from Java 14 on was previewed first, usually in non-LTS releases, so a team that moves only from LTS to LTS meets several finished features at each step, and the questions an interviewer asks about "Java 17" or "Java 21" are about these groups.

### How it actually works

**Feature releases and update releases.** Since JDK 10 a feature release ships every six months, in March and September: "The March 2018 release is JDK 10, the September 2018 release is JDK 11, and so forth". The first number of the version, `$FEATURE`, counts these releases; `$INTERIM` is always zero; `$UPDATE` "is incremented one month after `$FEATURE` is incremented, and every three months thereafter", and update releases are expected "never to include incompatible changes" [Doc: JEP 322](https://openjdk.org/jeps/322). JEP 322 replaced the JDK 9 scheme of JEP 223, which had itself dropped the `1.` prefix of `1.8.0_x` strings [Doc: JEP 223](https://openjdk.org/jeps/223). Code reads the numbers with `Runtime.version()` (since 9) and `Runtime.Version.feature()`, `interim()` and `update()` (since 10) [Src: JDK 25, java.lang.Runtime](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Runtime.java). In the lab, `Runtime.version().feature()` returns 25 and `interim()` returns 0 [Lab: ReleaseModelTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s01/ReleaseModelTest.java). Each release is forked from the main line three months before it ships and stabilized in three rampdown phases [Doc: JEP 3](https://openjdk.org/jeps/3).

**LTS is a support promise, not a kind of release.** The OpenJDK process is the same for every feature release. JEP 322 only gives "an implementor" a way to say that it "offers long-term support" for a release, through an `LTS` suffix in the version string [Doc: JEP 322](https://openjdk.org/jeps/322). Oracle's roadmap names 8, 11, 17, 21 and 25 as its LTS releases, says it "intends to make future LTS releases every two years", and lists Java 29 in September 2027 as the next one, a date marked "subject to change". For Oracle, a non-LTS release is "superseded" as soon as the next feature release appears [Doc: Oracle Java SE Support Roadmap](https://www.oracle.com/java/technologies/java-se-support-roadmap.html). Other vendors publish their own dates, listed in [VERSIONS.md "Support policies"](../VERSIONS.md#support-policies).

**Three kinds of not-yet-final.** JEP 12 defines a preview feature as one that is "fully specified, fully implemented, and yet impermanent": it exists to collect feedback and "may lead to it becoming permanent in a future Java SE Platform" [Doc: JEP 12](https://openjdk.org/jeps/12). It must not be experimental: "if an experimental feature in HotSpot is considered 25% 'done', then a preview feature in Java SE should be at least 95% 'done'". It uses the syntax intended for its final form, never a temporary package in `java.*`, and two rounds of preview are the norm [Doc: JEP 12](https://openjdk.org/jeps/12). An **incubator module** is different: it holds a non-final API in a `jdk.incubator.*` module, which is not part of Java SE and is not resolved by default, so an application on the class path must ask for it with `--add-modules` [Doc: JEP 11](https://openjdk.org/jeps/11). In the lab, `jdk.incubator.vector` [Incubator in Java 25, JEP 508] [Doc: JEP 508](https://openjdk.org/jeps/508) is present in the JDK's system modules but missing from the boot layer of a JVM started without that flag [Lab: ReleaseModelTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s01/ReleaseModelTest.java). An **experimental** feature is a HotSpot (the OpenJDK JVM) option that must be unlocked at run time; JEP 12's example is ZGC in JDK 11, "enabled via `java -XX:+UnlockExperimentalVMOptions -XX:+UseZGC`" [Doc: JEP 12](https://openjdk.org/jeps/12). Garbage collectors themselves are [09 § 4](09-jvm-garbage-collection.md#4-hotspot-collectors-and-how-the-jvm-picks-one)'s topic.

**At compile time, preview is all or nothing, and tied to one release.** All preview features are off by default, and an implementation "must not allow preview features to be enabled on an individual basis" [Doc: JEP 12](https://openjdk.org/jeps/12). `javac` takes `--enable-preview` "in conjunction with either `-source` or `--release`" [Doc: javac 25 man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/javac.html), and JEP 12 adds that the operand must be the compiler's own release [Doc: JEP 12](https://openjdk.org/jeps/12). The lab shows the three outcomes on JDK 25 [Lab: ReleaseModelTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s01/ReleaseModelTest.java):
- a primitive type pattern (`case byte b` on an `int`) [Preview in Java 25, JEP 507] [Doc: JEP 507](https://openjdk.org/jeps/507) without the flag fails with `compiler.err.preview.feature.disabled.plural`;
- `--release 24 --enable-preview` fails with `compiler.err.preview.not.latest` ("preview language features are only supported for release 25"), and `--enable-preview` alone fails with `compiler.err.preview.without.source.or.release`;
- `--release 25 --enable-preview` (or `-source 25 --enable-preview`) compiles, and `javac` still prints two notes, "uses preview features of Java SE 25" and "Recompile with -Xlint:preview for details". JEP 12 explains that this message cannot be suppressed "because developers must be unfailingly aware of their reliance on the Java SE $N version of a preview language feature".

**The class file records the dependency.** A class file starts with a magic number, then a minor and a major version ([01 §1](01-java-oop-fundamentals.md#1-how-java-runs) covers the major version and `UnsupportedClassVersionError`). "A class file with version number 69.65535 depends on the preview features of Java SE 25", and one with version M.65535 for an older M "may not be loaded, regardless of whether preview features are enabled" [Doc: JVMS 25 §4.1](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-4.html#jvms-4.1). JEP 12 gives the reason: it "prevents such class files from running years into the future, long after the preview features that were enjoyed by the developer have been removed or finalized in a different form" [Doc: JEP 12](https://openjdk.org/jeps/12). Only classes that use a preview feature are marked: in the lab, a class compiled with `--enable-preview` that uses only final features keeps version 69.0 [Lab: ReleaseModelTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s01/ReleaseModelTest.java).

**At run time, the JVM checks the mark when it defines the class.** The `java` launcher's `--enable-preview` "allows classes to depend on preview features of the release" [Doc: java 25 man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html), and without it `ClassLoader.defineClass` must fail for such bytes [Doc: JEP 12](https://openjdk.org/jeps/12). The lab shows both messages on JDK 25 [Lab: ReleaseModelTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s01/ReleaseModelTest.java):
- the preview class launched without the flag: `UnsupportedClassVersionError: Preview features are not enabled for PreviewMain (class file version 69.65535). Try running with '--enable-preview'`; with the flag it prints its output;
- the same bytes with the major version rewritten to 68, the header of a Java 24 preview class: `(class file version 68.65535) was compiled with preview features that are unsupported`, even in a JVM that would accept a plain 68.0 class.

JEP 12 also describes `-Xlog:class+preview`, which logs every loaded class that depends on preview features [Doc: JEP 12](https://openjdk.org/jeps/12).

**The map from Java 8 to 25, by LTS.** This guide teaches only features that are final in an LTS release (SYLLABUS §9 decision 22), so the map is grouped by the LTS step that brings each feature. A feature that became final in a non-LTS release belongs to the next LTS: records, final in 16, are a Java 17 feature for a team that moves from LTS to LTS. Each row names the final JEP and its release, read from the JEP's openjdk.org page; the previews are in [VERSIONS.md "Java language JEPs"](../VERSIONS.md#java-language-jeps-from-openjdkorg-jep-pages-checked-2026-11-28). Rows taught in another module link there.

| LTS step | Feature | Final JEP (release) | Taught in |
|---|---|---|---|
| Java 8 | Lambda expressions and default methods | [JEP 126](https://openjdk.org/jeps/126) (8) | [05 §1](05-java-lambdas-streams-optional.md#1-functional-interfaces-and-lambda-expressions) |
| Java 8 | Date and time API (`java.time`) | [JEP 150](https://openjdk.org/jeps/150) (8) | [§9](#9-date-and-time-from-date-and-calendar-to-javatime) |
| 8 → 11 | Module system | [JEP 261](https://openjdk.org/jeps/261) (9) | [§7](#7-the-module-system-jpms) |
| 8 → 11 | `var` for local variables; in lambda parameters | [JEP 286](https://openjdk.org/jeps/286) (10); [JEP 323](https://openjdk.org/jeps/323) (11) | [§2](#2-var-and-switch-expressions) |
| 8 → 11 | `HttpClient` (incubator in 9, [JEP 110](https://openjdk.org/jeps/110)) | [JEP 321](https://openjdk.org/jeps/321) (11) | [§8](#8-httpclient-and-the-library-changes-worth-knowing) |
| 11 → 17 | Switch expressions | [JEP 361](https://openjdk.org/jeps/361) (14) | [§2](#2-var-and-switch-expressions) |
| 11 → 17 | Text blocks | [JEP 378](https://openjdk.org/jeps/378) (15) | [06 §6](06-java-exceptions-strings-io.md#6-strings-the-pool-compact-strings-concatenation-and-the-string-api) |
| 11 → 17 | Pattern matching for `instanceof` | [JEP 394](https://openjdk.org/jeps/394) (16) | [§4](#4-pattern-matching-instanceof-record-patterns-and-unnamed-patterns) |
| 11 → 17 | Records | [JEP 395](https://openjdk.org/jeps/395) (16) | [02 §6](02-java-equality-immutability-records.md#6-records) |
| 11 → 17 | Sealed classes | [JEP 409](https://openjdk.org/jeps/409) (17) | [§3](#3-sealed-classes-and-interfaces) |
| 17 → 21 | Record patterns | [JEP 440](https://openjdk.org/jeps/440) (21) | [§4](#4-pattern-matching-instanceof-record-patterns-and-unnamed-patterns) |
| 17 → 21 | Pattern matching for `switch` | [JEP 441](https://openjdk.org/jeps/441) (21) | [§5](#5-pattern-matching-for-switch-guards-dominance-null-and-exhaustiveness) |
| 17 → 21 | Sequenced collections | [JEP 431](https://openjdk.org/jeps/431) (21) | [04 §1](04-java-collections-internals.md#1-the-collections-framework-interfaces-contracts-and-sequenced-collections) |
| 17 → 21 | Virtual threads | [JEP 444](https://openjdk.org/jeps/444) (21) | [14](14-concurrency-virtual-threads.md) |
| 21 → 25 | Unnamed variables and patterns | [JEP 456](https://openjdk.org/jeps/456) (22) | [§4](#4-pattern-matching-instanceof-record-patterns-and-unnamed-patterns) |
| 21 → 25 | Stream gatherers | [JEP 485](https://openjdk.org/jeps/485) (24) | [05](05-java-lambdas-streams-optional.md) |
| 21 → 25 | Module import declarations | [JEP 511](https://openjdk.org/jeps/511) (25) | [§6](#6-java-25-language-additions-module-import-declarations) |
| 21 → 25 | Compact source files and instance `main` methods | [JEP 512](https://openjdk.org/jeps/512) (25) | [Q01.02](01-java-oop-fundamentals.md#q01-02) |
| 21 → 25 | Flexible constructor bodies | [JEP 513](https://openjdk.org/jeps/513) (25) | [01 §5](01-java-oop-fundamentals.md#5-constructors-and-initialization-order) |
| 21 → 25 | Scoped values | [JEP 506](https://openjdk.org/jeps/506) (25) | [14](14-concurrency-virtual-threads.md) |

Garbage-collector changes over the same releases are [09 § 4](09-jvm-garbage-collection.md#4-hotspot-collectors-and-how-the-jvm-picks-one)'s. Features that are not final in any LTS are outside the guide: primitive types in patterns [Preview in Java 25, JEP 507] [Doc: JEP 507](https://openjdk.org/jeps/507), structured concurrency [Preview in Java 25, JEP 505] [Doc: JEP 505](https://openjdk.org/jeps/505), the Vector API (an incubator module, below) and string templates, which never reached a final release [Doc: JEP 465](https://openjdk.org/jeps/465). This section uses a primitive pattern only as a specimen of a preview feature, to show the mechanism.

### Code

The approach: give a build a way to prove that no preview class reaches production, by reading the version the compiler stamped into each class file instead of trusting the build flags.

1. Read the first eight bytes of a class file: the magic number `0xCAFEBABE`, then `minor_version` and `major_version` as unsigned 16-bit values [Doc: JVMS 25 §4.1](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-4.html#jvms-4.1).
2. Treat a minor version with all 16 bits set (65535) as "depends on the preview features of this release".
3. Encode the JVMS loading rule in one method, so the build can ask whether a class will load on the runtime it is deploying to.
4. Walk a directory, or the root of a JAR opened as a zip file system, and list every class that depends on preview features.

```java
// Excerpt of labs/java-language/src/main/java/dev/interview/javalanguage/m07/s01/ClassFileVersion.java
    public static ClassFileVersion of(byte[] classFile) {
        if (classFile.length < HEADER_BYTES) {
            throw new IllegalArgumentException("not a class file: " + classFile.length + " bytes");
        }
        ByteBuffer header = ByteBuffer.wrap(classFile, 0, HEADER_BYTES);
        if (header.getInt() != MAGIC) {
            throw new IllegalArgumentException("not a class file: wrong magic number");
        }
        int minor = Short.toUnsignedInt(header.getShort());
        int major = Short.toUnsignedInt(header.getShort());
        return new ClassFileVersion(major, minor);
    }

    // All 16 bits of minor_version set: the class depends on the preview features of its release.
    public boolean dependsOnPreview() {
        return minor == PREVIEW_MINOR;
    }

    // The Java SE release whose compiler targeted this file (52 is Java 8, 69 is Java 25).
    public int javaRelease() {
        return major - MAJOR_OF_RELEASE_ZERO;
    }

    // The JVMS §4.1 rule: a preview class loads only on its own release with preview enabled;
    // any other class loads on its own release or a later one.
    public boolean loadableOn(int runtimeFeature, boolean previewEnabled) {
        if (dependsOnPreview()) {
            return previewEnabled && javaRelease() == runtimeFeature;
        }
        return javaRelease() <= runtimeFeature;
    }
```

```java
// Excerpt of labs/java-language/src/main/java/dev/interview/javalanguage/m07/s01/PreviewClassScan.java
    public static List<Path> previewClasses(Path root) throws IOException {
        try (Stream<Path> files = Files.walk(root)) {
            return files.filter(PreviewClassScan::isClassFile)
                    .filter(PreviewClassScan::dependsOnPreview)
                    .sorted()
                    .toList();
        }
    }
```

The tests check the stamped versions against the real compiler: `--release 8`, `11`, `17`, `21` and `25` give major versions 52, 55, 61, 65 and 69, and a class that uses a primitive pattern reads as `69.65535` [Lab: ClassFileVersionTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s01/ClassFileVersionTest.java). The scan compiles two classes in one `--enable-preview` build, the way a build that turned the flag on for every module would, and finds only the one that uses a preview feature, both in a directory and inside a JAR [Lab: PreviewClassScanTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s01/PreviewClassScanTest.java). `loadableOn` agrees with what the JVM did in `ReleaseModelTest`: a 69.65535 class is refused without preview and accepted with it, a 68.65535 class is refused either way.

For trying a preview feature by hand, the flag goes on both tools. A source-file launch (`java --enable-preview Main.java`, [01 §1](01-java-oop-fundamentals.md#1-how-java-runs)) needs it only once, because the launcher passes `--enable-preview` to its in-memory compilation [Doc: java 25 man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html):

```bash
javac --release 25 --enable-preview -d out PreviewMain.java
java --enable-preview -cp out PreviewMain
```

### Failure modes and operations

- **A preview feature shipped to production.** The class files are pinned to one feature release, so the JDK upgrade that the security team asks for becomes a code change, and if the feature changed or was removed (string templates), a rewrite [Doc: JVMS 25 §4.1](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-4.html#jvms-4.1) [Doc: JEP 465](https://openjdk.org/jeps/465). The symptom is an `UnsupportedClassVersionError` naming "preview features" at start-up; `javap -v` on the class shows `minor version: 65535`, and `-Xlog:class+preview` lists every preview class that loads [Doc: JEP 12](https://openjdk.org/jeps/12). [Q07.03](#q07-03) works the incident end to end. The guard is a build step like `PreviewClassScan` and a pipeline that never passes `--enable-preview` to `javac` or `java` for production artifacts.
- **`--enable-preview` left in a shared build configuration.** Nothing breaks the day it is added, because only the classes that use a preview feature are marked [Lab: ReleaseModelTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s01/ReleaseModelTest.java). The first time someone uses one, the artifact silently becomes release-pinned. The build compiles, the tests pass, and the `javac` note is the only signal, which is why the scan reads the class files rather than the flags.
- **An incubator API in an application.** On the class path, the incubator module is not resolved by default, so the code fails at run time until `--add-modules jdk.incubator.<name>` is added, and the JVM then warns that incubator modules are in use [Doc: JEP 11](https://openjdk.org/jeps/11) [Lab: ReleaseModelTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s01/ReleaseModelTest.java). The API can change in every release: the Vector API was in its tenth incubator round in JDK 25 ([VERSIONS.md](../VERSIONS.md#java-concurrency-jeps-from-openjdkorg-jep-and-release-pages)).
- **Running a release nobody supports any more.** Oracle treats a non-LTS release as superseded as soon as the next feature release ships; an LTS release has dated premier and extended support per vendor [Doc: Oracle Java SE Support Roadmap](https://www.oracle.com/java/technologies/java-se-support-roadmap.html) ([VERSIONS.md "Support policies"](../VERSIONS.md#support-policies)). The observable is the version string in `java -version` or `Runtime.version()` on each host, compared against the vendor's dates. Update releases arrive one month after each feature release and then every three months [Doc: JEP 322](https://openjdk.org/jeps/322), so patching is a quarterly routine, not a project.
- **Compiling with `-source`/`-target` instead of `--release`.** The class files claim an old release but can call APIs that do not exist there; [01 §1](01-java-oop-fundamentals.md#1-how-java-runs) and [Q01.03](01-java-oop-fundamentals.md#q01-03) cover it.

Load has no part in this topic: the release model decides what runs, not how fast; the start-up checks above are the only runtime behavior.

> [!NOTE]
> **Version notes.** Java 9: `--release N` compiles against the API of release N [Final since Java 9, JEP 247] [Doc: JEP 247](https://openjdk.org/jeps/247); the version string loses its `1.` prefix and `Runtime.version()` appears [Doc: JEP 223](https://openjdk.org/jeps/223) [Src: JDK 25, java.lang.Runtime](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Runtime.java). Java 10: time-based versioning with `feature()`, `interim()`, `update()` [Final since Java 10, JEP 322] [Doc: JEP 322](https://openjdk.org/jeps/322). Java 12: preview features arrive with the first preview language feature, switch expressions, and class files get minor version 65535 for them [Doc: JEP 12](https://openjdk.org/jeps/12) [Doc: JEP 325](https://openjdk.org/jeps/325) [Doc: JVMS 25 §4.1](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-4.html#jvms-4.1); in Java 12 and 13 the APIs tied to preview features were "terminally deprecated at birth", a practice later dropped [Doc: JEP 12](https://openjdk.org/jeps/12). Java 23: string templates removed after two previews [Doc: JEP 465](https://openjdk.org/jeps/465).

### Best practices and anti-patterns

- Build production artifacts without `--enable-preview`, and fail the build if any class file has minor version 65535, because the JVM loads such a class only on the release that compiled it [Doc: JVMS 25 §4.1](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-4.html#jvms-4.1), and `javac` marks only the classes that use the feature, so checking the flags is not enough [Lab: PreviewClassScanTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s01/PreviewClassScanTest.java).
- Try preview features in a separate module, branch or throwaway project, because JEP 12 exists to collect feedback, and its authors "very strongly" recommend that programs using preview APIs are not distributed [Doc: JEP 12](https://openjdk.org/jeps/12).
- Compile with `--release N` for the oldest runtime you deploy to, because it checks the API as well as the class-file version ([01 §1](01-java-oop-fundamentals.md#1-how-java-runs)).
- Run CI on the newest feature release as well as on your LTS, because each feature release can remove APIs deprecated for removal earlier (the Applet API in JDK 26, [VERSIONS.md](../VERSIONS.md#java-jep-statuses)), and finding that out one release at a time is cheaper than all at once at the next LTS.
- Read the version with `Runtime.version().feature()`, not by parsing `java.version`, because the string format changed twice (JEP 223 in 9, JEP 322 in 10) and old parsers that expect `1.x` misread `25` [Doc: JEP 223](https://openjdk.org/jeps/223) [Doc: JEP 322](https://openjdk.org/jeps/322).
- Keep incubator modules out of libraries you publish, because an incubator API is "not part of the Java SE Platform" and needs `--add-modules` from every application that uses your library [Doc: JEP 12](https://openjdk.org/jeps/12) [Doc: JEP 11](https://openjdk.org/jeps/11).
- **Security:** apply each quarterly update release, and plan the move off a release before its vendor support ends, because security fixes ship in update releases and an unsupported release gets none [Doc: JEP 322](https://openjdk.org/jeps/322) [Doc: Oracle Java SE Support Roadmap](https://www.oracle.com/java/technologies/java-se-support-roadmap.html).

### Misconceptions and traps

- *"LTS releases are special builds with more features."* Every feature release goes through the same process and gets the features that are ready [Doc: JEP 3](https://openjdk.org/jeps/3); LTS is a vendor's support commitment, signalled by an `LTS` suffix that "the implementor" chooses to add [Doc: JEP 322](https://openjdk.org/jeps/322). The myth comes from teams that skip non-LTS releases and so see features arrive in batches at each LTS.
- *"Preview means beta quality."* A preview feature is "fully specified, fully implemented, and yet impermanent", at least "95% done", and must not be experimental [Doc: JEP 12](https://openjdk.org/jeps/12). What is not guaranteed is its permanence, not its quality. The word "preview" suggests a beta because that is what it means for most products.
- *"Preview features always become final."* String templates were previewed twice and then removed [Doc: JEP 465](https://openjdk.org/jeps/465). Most previews did become final, which is why the exception surprises people.
- *"A class compiled with preview features today will run on the next JDK with `--enable-preview`."* It will not: a JVM refuses M.65535 for any older M "regardless of whether preview features are enabled" [Doc: JVMS 25 §4.1](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-4.html#jvms-4.1) [Lab: ReleaseModelTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s01/ReleaseModelTest.java). The belief comes from Java's usual promise that old class files run on new JVMs, which holds only for classes that do not depend on preview features.
- *"`--enable-preview` turns on the one feature I want."* It turns on every preview feature of that release; enabling them one at a time is not allowed [Doc: JEP 12](https://openjdk.org/jeps/12). Flags such as `-XX:+UseZGC` that do select one feature are HotSpot options, a different mechanism.
- *"Every class compiled with `--enable-preview` is marked as preview."* Only classes that use a preview feature get 65535 [Lab: ReleaseModelTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s01/ReleaseModelTest.java). The myth leads to trusting the build flag in both directions: assuming a flagged build is always pinned, or that an unflagged-looking artifact is safe without reading its classes.

Questions that drill this section: [Q07.01](#q07-01), [Q07.02](#q07-02), [Q07.03](#q07-03).

## 2. `var` and `switch` expressions
### The problem it solves

A shipping service prices parcels with a Java 8 `switch` statement over a `ParcelSize` enum. Two bugs reach production in one year. First, a developer deletes a `break` while editing the `LARGE` case, so large parcels fall through into the `OVERSIZED` code and are charged the oversized price; nothing in the compiler or the tests that existed at the time flagged it, because fall-through is what a colon-form `switch` does [Doc: JLS 25 §14.11.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.11.3). Second, the product team adds a `PALLET` size. The compiler is silent again: a `switch` statement over an enum does not have to cover every constant [Doc: JLS 25 §14.11.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.11.2), so one pricing method throws from its `default` at checkout and another returns its initial value of zero. Around those methods, declarations such as `Map<ParcelSize, List<Map.Entry<String, Integer>>> rates = new HashMap<ParcelSize, List<Map.Entry<String, Integer>>>();` repeat the type on both sides and bury the logic. Java 10's `var` removes the repetition, and Java 14's switch expressions turn both pricing bugs into compile errors.

### Mental model

`var` is a label you let the compiler print. The box still has exactly one static type, fixed when the code compiles; you only stopped writing it on the left because the compiler already computed it from the right [Doc: JEP 286](https://openjdk.org/jeps/286). Nothing becomes dynamic. A **switch expression** is a lookup table that must have an entry for every possible key, and that hands back a value. A classic `switch` statement is a list of jump targets: the code jumps to the first matching label and keeps running until something stops it, and keys with no label are simply skipped.

```mermaid
flowchart TD
    A[Evaluate the selector] --> B{null?}
    B -- "yes, no case null" --> N[NullPointerException]
    B -- no --> C{A label applies?}
    C -- "yes, arrow rule" --> D[Expression value, or a block that yields or throws]
    C -- "yes, colon group" --> E[Run statements, falling through, until yield]
    C -- "no: impossible if it compiled, unless a class changed later" --> M[MatchException]
    D --> R[Value of the switch expression]
    E --> R
```

What to notice: the compiler refuses a switch expression that is not exhaustive, so the `MatchException` branch is reachable only when a class the switch depends on was recompiled after it, for example an enum that gained a constant. The compile-time check has a runtime backstop.

### How it actually works

**Where `var` is allowed.** `var` replaces the type in a local variable declaration with an initializer, and the JLS lists where local variable declarations occur: a declaration statement in a block, the header of a basic `for`, the header of an enhanced `for`, the resource specification of a try-with-resources statement, and a pattern [Doc: JLS 25 §14.4](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.4). Since Java 11 it can also declare the parameters of an implicitly typed lambda, so that annotations fit without writing the type: `(@NonNull var x, @NonNull var y) -> x + y`. A lambda must then use `var` for all its parameters or for none [Doc: JEP 323](https://openjdk.org/jeps/323). JEP 286 rules out "method formals, constructor formals, method return types, fields, catch formals, or any other kind of variable declaration" [Doc: JEP 286](https://openjdk.org/jeps/286), because those types are part of a contract other code compiles against, not a detail of one method body. The lab compiles each rejected form and records the key `javac` reports [Lab: VarRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s02/VarRulesTest.java):

| Declaration | Why it is rejected | `javac` key |
|---|---|---|
| `var x;` | no initializer to infer from | `compiler.err.cant.infer.local.var.type` |
| `var x = null;` | the null type is not a usable variable type | `compiler.err.cant.infer.local.var.type` |
| `var x = {1, 2};` | an array initializer has no type of its own | `compiler.err.cant.infer.local.var.type` |
| `var f = () -> "hi";`, `var f = String::length;` | a lambda or method reference needs a target type | `compiler.err.cant.infer.local.var.type` |
| `var g = (g = 7);` | the initializer refers to the variable | `compiler.err.cant.infer.local.var.type` |
| a field, a method parameter, a return type, a `catch` parameter | not a local variable declaration | `compiler.err.restricted.type.not.allowed.here` |
| `var a = 1, b = 2;` | more than one declarator | `compiler.err.restricted.type.not.allowed.compound` |
| `var a[] = new int[1];` | bracket pairs on the name | `compiler.err.restricted.type.not.allowed.array` |
| `(var x, y) -> x + y` | `var` on some lambda parameters only | `compiler.err.invalid.lambda.parameter.declaration` |

The first five share one key and differ only in the reason `javac` appends, which the lab checks is different for each [Lab: VarRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s02/VarRulesTest.java). The JLS states the same rules: one declarator, no bracket pairs, an initializer that is not an array initializer and does not refer to the variable [Doc: JLS 25 §14.4](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.4).

**What `var` infers.** The compiler types the initializer "as if it did not appear in an assignment context", as a standalone expression, and the variable gets the upward projection of that type (a supertype with no capture variables, so a wildcard capture never leaks into later statements). The null type is an error, and so are a lambda and a method reference, because both need a target type and a standalone expression has none [Doc: JLS 25 §14.4.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.4.1). Three consequences come up in interviews:
- The inferred type can be one you cannot write. The JLS examples include the type of an anonymous class and an intersection type from a cast such as `(CharSequence & Comparable<String>) "x"` [Doc: JLS 25 §14.4.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.4.1). In the lab, a `var` holding `new Object() { int count; }` can use `count`, while the same initializer assigned to `Object` fails with `compiler.err.cant.resolve.location`, and the intersection variable can call both `length()` and `compareTo` [Lab: VarRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s02/VarRulesTest.java).
- An integer literal infers `int`. `byte flags = 0;` compiles because the constant is narrowed in the assignment, but `var flags = 0;` is an `int`, so a later `byte b = flags;` fails with `compiler.err.prob.found.req` [Lab: VarRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s02/VarRulesTest.java). The OpenJDK style guide warns about exactly this case [Doc: LVTI style guidelines](https://openjdk.org/projects/amber/guides/lvti-style-guide).
- With no target type, the diamond and generic methods fall back to their broadest inference, so `var list = new ArrayList<>();` is an `ArrayList<Object>` [Doc: LVTI style guidelines](https://openjdk.org/projects/amber/guides/lvti-style-guide). [Q03.05](03-java-generics.md#q03-05) drills that interaction.

**`var` and `yield` are contextual keywords.** `var` is not a reserved keyword: it means "inferred type" only where the grammar expects a local variable type or a lambda parameter type, and elsewhere it is an identifier [Doc: JLS 25 §3.9](https://docs.oracle.com/javase/specs/jls/se25/html/jls-3.html#jls-3.9). The one thing it cannot name is a type, because a `TypeIdentifier` is any identifier "but not `permits`, `record`, `sealed`, `var`, or `yield`" [Doc: JLS 25 §3.8](https://docs.oracle.com/javase/specs/jls/se25/html/jls-3.html#jls-3.8). In the lab `var var = 1;` compiles, and `class var {}` fails with `compiler.err.restricted.type.not.allowed` [Lab: VarRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s02/VarRulesTest.java). This kept old code that used `var` as a variable, method or package name compiling; JEP 286 called it a "reserved type name" [Doc: JEP 286](https://openjdk.org/jeps/286), and the JLS has listed it among the contextual keywords since Java 17 [Doc: JLS 17 §3.9](https://docs.oracle.com/javase/specs/jls/se17/html/jls-3.html#jls-3.9). `yield` works the same way: a class named `yield` is rejected, and an unqualified call `yield(1)` to a method named `yield` is read as a `yield` statement, so it must be written `A.yield(1)` or `this.yield(1)` [Doc: JEP 361](https://openjdk.org/jeps/361). In the lab the unqualified call fails with `compiler.err.no.switch.expression.qualify` [Lab: SwitchExpressionTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s02/SwitchExpressionTest.java).

**Two independent choices: label form and statement or expression.** JEP 361 lets "either a statement or an expression" use "either traditional `case ... :` labels (with fall through) or new `case ... ->` labels (with no fall through)" [Doc: JEP 361](https://openjdk.org/jeps/361), so there are four combinations, and fall-through belongs to the label form, not to the statement. An arrow rule runs exactly one expression, block or `throw`, and one label can list several constants (`case SMALL, MEDIUM ->`) [Doc: JLS 25 §15.28](https://docs.oracle.com/javase/specs/jls/se25/html/jls-15.html#jls-15.28). In the lab, a switch expression with colon labels still falls through from `case 1` into `case 2` until a `yield` [Lab: SwitchExpressionTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s02/SwitchExpressionTest.java). The two forms cannot be mixed in one `switch` (`compiler.err.switch.mixing.case.types`).

**How a switch expression produces its value.** An arrow rule's expression is a result expression; inside a block, or in colon groups, the value comes from `yield`. A rule block that can complete normally, or a last statement group that can, is a compile error, and `break`, `continue` and `return` cannot jump out of a switch expression [Doc: JLS 25 §15.28.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-15.html#jls-15.28.1) [Doc: JLS 25 §14.21](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.21). The lab records the keys: `compiler.err.break.outside.switch.expression`, `compiler.err.continue.outside.switch.expression`, `compiler.err.return.outside.switch.expression`, `compiler.err.rule.completes.normally`, `compiler.err.switch.expression.completes.normally`, and `compiler.err.no.switch.expression` for a `yield` inside a `switch` statement [Lab: SwitchExpressionTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s02/SwitchExpressionTest.java). The `yield` statement exists because JDK 12's first preview overloaded `break` with a value, and feedback found that confusing; JEP 354 introduced `yield` in JDK 13's second preview "and restored the original meaning of `break`" [Doc: JEP 361](https://openjdk.org/jeps/361) [Doc: JEP 325](https://openjdk.org/jeps/325) [Doc: JEP 354](https://openjdk.org/jeps/354). In an assignment or invocation context a switch expression is a poly expression and takes the target type; standalone, its type comes from its result expressions: their common type if they share one, otherwise `boolean`, a numeric promotion, or the least upper bound of the boxed types [Doc: JLS 25 §15.28.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-15.html#jls-15.28.1).

**Exhaustiveness: who has to cover every case.** A switch expression must be exhaustive [Doc: JLS 25 §15.28.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-15.html#jls-15.28.1). It is when it has a `default`, or when its unguarded case elements cover the selector type, and for an enum that means naming every constant; "a `default` label is permitted, but not required" then [Doc: JLS 25 §14.11.1.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.11.1.1). An `int` selector can only be covered by a `default`. A `switch` statement must be exhaustive only if it is **enhanced**: its selector type is not `char`, `byte`, `short`, `int`, their wrappers, `String` or an enum, or it has a pattern or `case null` label. The JLS keeps old statements unchecked "for compatibility reasons" and notes that the silent miss "is often the cause of difficult-to-detect bugs" [Doc: JLS 25 §14.11.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.11.2). The lab shows all four outcomes: a switch expression missing an enum constant and an `int` switch expression without `default` fail with `compiler.err.not.exhaustive`; an arrow-form statement missing a constant compiles; the same statement with a `case null` label, and a pattern statement over `Object`, fail with `compiler.err.not.exhaustive.statement` [Lab: SwitchExpressionTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s02/SwitchExpressionTest.java). Patterns, guards and sealed types in `switch` are [§5](#5-pattern-matching-for-switch-guards-dominance-null-and-exhaustiveness)'s topic.

**The runtime backstop.** If the selector is `null` and no `case null` applies, the switch throws `NullPointerException`; if no label applies to a non-null value, it throws `MatchException` [Doc: JLS 25 §15.28.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-15.html#jls-15.28.2), a class added in Java 21 [Src: JDK 25, java.lang.MatchException](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/MatchException.java). For an exhaustive enum switch this "fails to match only if the enum class is changed after the switch has been compiled" [Doc: JEP 441](https://openjdk.org/jeps/441). The lab builds exactly that: it compiles a `Shipping` class against `enum Size { S, M, L }`, recompiles only the enum with an `XL` constant, and loads both through a fresh class loader. `cost(L)` still returns 3, `cost(XL)` throws `MatchException`, `cost(null)` throws `NullPointerException`, and an arrow-form statement over the same enum silently keeps its initial value for `XL` [Lab: SwitchExpressionTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s02/SwitchExpressionTest.java).

**How `javac` compiles an enum switch.** It does not switch on the constants' ordinals directly, because they can change when the enum is recompiled. `javac` 25 generates a synthetic class (`Shipping$1`) whose static `int[]` field `$SwitchMap$Size` maps each constant's current `ordinal()` to the case number it knew at compile time; the switch indexes that array and runs a `tableswitch` on the result. In the lab the array read against the new enum is `[1, 2, 3, 0]`: `XL` gets 0, which no case uses, so the code reaches the compiler-generated default that throws [Lab: SwitchExpressionTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s02/SwitchExpressionTest.java). This layout is a `javac` implementation choice, not part of the JLS; only the exception is specified. Compiled with `--release 17`, the same switch throws `IncompatibleClassChangeError` instead, which is what the Java 17 JLS specified [Doc: JLS 17 §15.28.2](https://docs.oracle.com/javase/specs/jls/se17/html/jls-15.html#jls-15.28.2) [Lab: SwitchExpressionTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s02/SwitchExpressionTest.java); JEP 441 changed it "to align with pattern switch semantics" [Doc: JEP 441](https://openjdk.org/jeps/441).

### Code

The approach: price each parcel size with a switch expression and no `default`, so that the compiler, not a reviewer, notices when a size is added.

1. Return the `switch` directly, so every size must produce a value.
2. Group sizes with the same price in one label (`case SMALL, MEDIUM`).
3. Put the one size that needs a computation in a block that ends with `yield`.
4. Leave out `default`: with every constant named, the switch is exhaustive, and a new constant becomes a compile error here.

```java
// Excerpt of labs/java-language/src/main/java/dev/interview/javalanguage/m07/s02/ShippingQuote.java
    public static int priceCents(ParcelSize size, int weightGrams) {
        return switch (size) {
            case SMALL, MEDIUM -> 450;
            case LARGE -> 900;
            case OVERSIZED -> {
                int extraKilos = Math.ceilDiv(Math.max(0, weightGrams - INCLUDED_GRAMS), 1_000);
                yield OVERSIZED_BASE_CENTS + extraKilos * CENTS_PER_EXTRA_KILO;
            }
        };
    }
```

In the lab an oversized parcel of 12,500 g costs 2,450 cents (three started kilos over the included 10 kg) [Lab: SwitchExpressionTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s02/SwitchExpressionTest.java).

`var` earns its place where the type is obvious or cannot be written. Here it holds an ad hoc accumulator: an anonymous class with two fields, a type no declaration could name.

```java
// Excerpt of labs/java-language/src/main/java/dev/interview/javalanguage/m07/s02/RunningTotals.java
    public static String summarize(List<Integer> amountsCents) {
        var totals = new Object() {
            int count;
            long sumCents;
        };
        for (var amount : amountsCents) {
            totals.count++;
            totals.sumCents += amount;
        }
        return totals.count + " payments, " + totals.sumCents + " cents";
    }
```

`summarize(List.of(1_250, 999, 4_000))` returns `"3 payments, 6249 cents"` [Lab: VarRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s02/VarRulesTest.java). A record would be the better choice once the accumulator leaves the method.

#### Legacy

The Java 8 form of the same method is a statement that assigns a variable. Every group needs its `break`, and the `default` is not optional: without it `return cents` fails with `compiler.err.var.might.not.have.been.initialized`, because an enum `switch` statement is not checked for exhaustiveness, so `cents` may be unassigned [Lab: SwitchExpressionTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s02/SwitchExpressionTest.java). That `default` is also what turns a forgotten size into a runtime exception instead of a compile error.

```java
// Excerpt of labs/java-language/src/main/java/dev/interview/javalanguage/m07/s02/LegacyShippingQuote.java
    public static int priceCents(ParcelSize size, int weightGrams) {
        int cents;
        switch (size) {
            case SMALL:
            case MEDIUM:
                cents = 450;
                break;
            case LARGE:
                cents = 900;
                break;
            case OVERSIZED:
                int extraKilos = Math.ceilDiv(Math.max(0, weightGrams - ShippingQuote.INCLUDED_GRAMS), 1_000);
                cents = ShippingQuote.OVERSIZED_BASE_CENTS + extraKilos * ShippingQuote.CENTS_PER_EXTRA_KILO;
                break;
            default:
                throw new IllegalArgumentException("unpriced size " + size);
        }
        return cents;
    }
```

The lab checks that both methods agree for every size at six weights [Lab: SwitchExpressionTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s02/SwitchExpressionTest.java). Migrating is mechanical: each group becomes an arrow rule, each `break` disappears, the assignment becomes the result, and the `default` goes once every constant is named.

### Failure modes and operations

Both features are compile-time constructs, so load, timeouts and contention play no part in how they behave. One failure does reach production:
- **An enum changed after the switch was compiled.** A library or another module adds a constant and is redeployed without recompiling its clients. Switch expressions over that enum then throw `MatchException`, with no message, for the new constant, and enum `switch` statements silently skip it [Lab: SwitchExpressionTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s02/SwitchExpressionTest.java). The stack trace points at the `switch`, and recompiling the client turns the problem into a `compiler.err.not.exhaustive` that names the gap. On a Java 17 build the same failure is an `IncompatibleClassChangeError`, which is easy to misread as a classpath conflict. [§5](#5-pattern-matching-for-switch-guards-dominance-null-and-exhaustiveness) covers the sealed-type version of this failure and [Q07.13](#q07-13) works the incident.

> [!NOTE]
> **Version notes.** Java 10: `var` for local variables [Final since Java 10, JEP 286] [Doc: JEP 286](https://openjdk.org/jeps/286). Java 11: `var` in implicitly typed lambda parameters [Final since Java 11, JEP 323] [Doc: JEP 323](https://openjdk.org/jeps/323). Java 12: switch expressions as a preview, with `break value` [Doc: JEP 325](https://openjdk.org/jeps/325). Java 13: second preview, `yield` replaces `break value` [Doc: JEP 354](https://openjdk.org/jeps/354). Java 14: switch expressions final [Final since Java 14, JEP 361] [Doc: JEP 361](https://openjdk.org/jeps/361). Java 17: the JLS lists `var` and `yield` as contextual keywords [Doc: JLS 17 §3.9](https://docs.oracle.com/javase/specs/jls/se17/html/jls-3.html#jls-3.9). Java 21: any reference type as a selector, `case null`, enhanced `switch` statements must be exhaustive [Doc: JLS 25 §14.11.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.11.2), and an unmatched enum switch throws `MatchException` instead of `IncompatibleClassChangeError` [Changed in Java 21: MatchException] [Doc: JEP 441](https://openjdk.org/jeps/441).

### Best practices and anti-patterns

- Prefer a switch expression without `default` over an enum you own, because the compiler then reports every switch that misses a new constant [Doc: JLS 25 §14.11.1.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.11.1.1), and JEP 361 calls relying on the implicit default "more robust code" for that reason [Doc: JEP 361](https://openjdk.org/jeps/361).
- Use arrow labels in `switch` statements too, because they remove fall-through and its `break` bookkeeping; keep colon labels only where falling through is the point, and comment it.
- Remember that an arrow-form `switch` statement over an enum is still not checked for exhaustiveness, because it is not an enhanced statement [Doc: JLS 25 §14.11.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.11.2); when every case must be handled, write it as an expression that returns a value.
- Use `var` when the initializer already tells the reader the type (`var orders = new ArrayList<Order>()`, `var path = Path.of("orders.csv")`), and keep the type when it does not (`var result = service.process(input)`), because, in the style guide's words, code is "read much more often than it is written" [Doc: LVTI style guidelines](https://openjdk.org/projects/amber/guides/lvti-style-guide).
- Give `var` variables descriptive names, because the name now carries the information the type used to [Doc: LVTI style guidelines](https://openjdk.org/projects/amber/guides/lvti-style-guide).
- Avoid `var` with numeric literals that should be `byte`, `short`, `long` or `float`, because the literal infers `int` or `double` [Lab: VarRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s02/VarRulesTest.java), and with the diamond, because it infers `Object` type arguments ([Q03.05](03-java-generics.md#q03-05)).
- Recompile the clients of an enum when you add a constant, and treat a `MatchException` in production as a deployment that skipped a build, because the bytecode of every client still holds the old switch map [Lab: SwitchExpressionTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s02/SwitchExpressionTest.java).

### Misconceptions and traps

- *"`var` makes Java dynamically typed."* The type is inferred once, at compile time, and never changes; assigning a value of another type later is a compile error [Doc: JEP 286](https://openjdk.org/jeps/286) [Doc: JLS 25 §14.4.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.4.1). The myth comes from JavaScript's `var`, which really is untyped.
- *"`var` is a keyword."* It is a contextual keyword: `var var = 1;` compiles, only a type named `var` is rejected [Doc: JLS 25 §3.9](https://docs.oracle.com/javase/specs/jls/se25/html/jls-3.html#jls-3.9) [Lab: VarRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s02/VarRulesTest.java). It reads like one because it sits where a type keyword such as `int` would.
- *"`var` infers the interface type."* `var list = new ArrayList<String>()` is an `ArrayList<String>`, not a `List<String>`; the style guide says not to worry about it for locals, because when the variable's scope is small the risk that code depends on the concrete type is limited [Doc: LVTI style guidelines](https://openjdk.org/projects/amber/guides/lvti-style-guide). The belief carries over the "program to the interface" habit from fields and parameters.
- *"A switch expression over an enum needs a `default`."* Naming every constant is enough, and adding `default` throws away the compile error you get when a constant is added [Doc: JLS 25 §14.11.1.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.11.1.1). The habit comes from `switch` statements, where definite assignment forces a `default` [Lab: SwitchExpressionTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s02/SwitchExpressionTest.java).
- *"Arrow labels are only for switch expressions"* and its mirror, *"switch expressions never fall through."* Label form and statement-or-expression are independent: a statement can use arrows, and an expression with colon labels falls through until `yield` [Doc: JEP 361](https://openjdk.org/jeps/361) [Lab: SwitchExpressionTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s02/SwitchExpressionTest.java). Most examples show the two new things together, so they are learned as one.
- *"An arrow-form `switch` statement is checked for exhaustiveness."* Only enhanced statements are; an enum statement becomes enhanced only with a pattern or `case null` label [Lab: SwitchExpressionTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s02/SwitchExpressionTest.java). Before Java 21 no `switch` statement was checked; since Java 21 the enhanced ones are [Doc: JLS 25 §14.11.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.11.2). The myth comes from switch expressions, which are always checked and are where most people first meet the arrow form, so the check gets attributed to the arrow instead of to the expression.
- *"An exhaustive enum switch can never fail at run time."* It can, with `MatchException`, after the enum is recompiled with a new constant; before Java 21 the error was `IncompatibleClassChangeError` [Changed in Java 21: MatchException] [Doc: JEP 441](https://openjdk.org/jeps/441) [Lab: SwitchExpressionTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s02/SwitchExpressionTest.java). The compiler's check covers only the enum it saw, and that is where the myth comes from: a compile-time guarantee about one version of the enum is read as a run-time guarantee about every version.

Questions that drill this section: [Q07.04](#q07-04), [Q07.05](#q07-05), and [Q03.05](03-java-generics.md#q03-05) for `var` with the diamond.

## 3. Sealed classes and interfaces
### The problem it solves

A payments team publishes a `Payment` interface with three implementations: `Card`, `BankTransfer` and `Wallet`. The fee service and the fraud-scoring service both dispatch on the concrete type with an `instanceof` chain that ends in `throw new IllegalArgumentException("unknown payment type")`. A second team, which depends on the library, adds `Voucher implements Payment` in its own JAR to run a promotion. Everything compiles, because any class may implement a public interface and `javac` cannot tell whether an `instanceof` chain covers every subtype [Doc: JEP 409](https://openjdk.org/jeps/409). The first voucher checkout fails in production at the `throw`. The library authors never meant `Payment` to be extended: it lists the kinds of payment the business accepts. Before Java 17 they could make a class `final` (no subclasses at all) or package-private (no access at all), but not "public to use, closed to extend" [Doc: JEP 409](https://openjdk.org/jeps/409). Sealed classes and interfaces put the list of subtypes into the type itself, so the compiler and the JVM reject the voucher, and a `switch` over `Payment` that misses a kind fails to compile.

### Mental model

A sealed type is a door with a guest list written on it. Every class that claims to extend the type is checked against the list twice: by `javac` when the code compiles and by the JVM when the class is loaded. Each guest on the list must also say whether it brings guests of its own: `final` (nobody), `sealed` (its own list) or `non-sealed` (an open door from then on). Because the list is complete, code that handles each name on it has handled every case, and the compiler can check that it did.

```mermaid
classDiagram
    class Payment {
        <<sealed interface>>
        amountCents() long
    }
    class Card {
        <<record>>
        last4 String
        amountCents long
    }
    class BankTransfer {
        <<record>>
        iban String
        amountCents long
    }
    class Wallet {
        <<non-sealed interface>>
        provider() String
    }
    class PartnerWallet {
        <<record in another file>>
    }
    Payment <|.. Card
    Payment <|.. BankTransfer
    Payment <|-- Wallet
    Wallet <|.. PartnerWallet
```

What to notice: `Payment` names exactly three direct subtypes, and two of them are records, which are final. `Wallet` is `non-sealed`, so partners can add wallets anywhere, but every one of them is still a `Wallet`. A `switch` over `Payment` therefore stays exhaustive with three cases; the compiler's knowledge stops at `Wallet`, and below it the hierarchy is open again.

### How it actually works

**Declaring a sealed type.** The `sealed` modifier goes on a class or an interface, and the `permits` clause after its `extends` and `implements` clauses names the permitted direct subclasses (and, for an interface, its permitted direct subinterfaces) [Doc: JLS 25 §8.1.6](https://docs.oracle.com/javase/specs/jls/se25/html/jls-8.html#jls-8.1.6) [Doc: JLS 25 §9.1.4](https://docs.oracle.com/javase/specs/jls/se25/html/jls-9.html#jls-9.1.4). Every class named there must really extend the sealed type directly, and every class that has a sealed direct supertype must be declared `final`, `sealed` or `non-sealed`, "either explicitly or implicitly"; the JLS says the point is to avoid "accidentally exposing a sealed class hierarchy to unwanted subclassing" [Doc: JLS 25 §8.1.1.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-8.html#jls-8.1.1.2). An interface cannot be `final`, so a subinterface of a sealed interface is either `sealed` or `non-sealed` [Doc: JLS 25 §9.1.1.4](https://docs.oracle.com/javase/specs/jls/se25/html/jls-9.html#jls-9.1.1.4). The lab compiles each broken hierarchy and records the key `javac` reports [Lab: SealedRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s03/SealedRulesTest.java):

| Hierarchy | Rule it breaks | `javac` key |
|---|---|---|
| `sealed interface Shape permits Circle {}` and `class Circle implements Shape {}` | a permitted subclass must say `final`, `sealed` or `non-sealed` | `compiler.err.non.sealed.sealed.or.final.expected` |
| a `Square` that implements `Shape` but is not in `permits` | only listed classes may extend | `compiler.err.cant.inherit.from.sealed` |
| `interface Shape permits Circle {}` | `permits` needs `sealed` | `compiler.err.invalid.permits.clause` |
| `sealed class Shape permits Circle {}` with a `Circle` that does not extend it | each listed class must be a direct subclass | `compiler.err.invalid.permits.clause` |
| `permits Circle, Circle` | a class may be listed once | `compiler.err.invalid.permits.clause` |
| `sealed interface Shape {}` alone in its file | a sealed type needs at least one permitted subclass | `compiler.err.sealed.class.must.have.subclasses` |
| `non-sealed class Shape {}` | `non-sealed` needs a sealed direct supertype | `compiler.err.non.sealed.with.no.sealed.supertype` |
| `non-sealed class Splat extends Blob`, where `Blob` is already `non-sealed` | the same rule: `Blob` is not sealed | `compiler.err.non.sealed.with.no.sealed.supertype` |
| `final sealed class Circle` | the three modifiers exclude each other | `compiler.err.illegal.combination.of.modifiers` |
| a local or an anonymous class implementing `Shape` | it has no canonical name, so it can never be permitted | `compiler.err.local.classes.cant.extend.sealed` |

**Implicit modifiers: records and enums.** A record class is implicitly final, and an enum class is implicitly final or implicitly sealed, "so it can implement a sealed interface" [Doc: JLS 25 §8.1.1.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-8.html#jls-8.1.1.2). An enum is sealed exactly when at least one constant has a class body, and its permitted subclasses are the anonymous classes those bodies declare [Doc: JLS 25 §8.9](https://docs.oracle.com/javase/specs/jls/se25/html/jls-8.html#jls-8.9) ([01 §12](01-java-oop-fundamentals.md#12-enums) shows the bodies). In the lab, `enum Op { PLUS { }, MINUS }` reports `isSealed()` true with the single permitted subclass `Op$1`, and an enum without bodies reports false; a record and an enum implement a sealed interface with no modifier at all [Lab: SealedRuntimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s03/SealedRuntimeTest.java) [Lab: SealedRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s03/SealedRulesTest.java).

**Where permitted subclasses may live.** A **compilation unit** is one source file, the **unnamed module** is where all code on the class path lives, and a **named module** is one declared by a `module-info.java` ([§7](#7-the-module-system-jpms)). If the sealed class is in a named module, every permitted subclass must be in the same module; if it is in the unnamed module, every permitted subclass must be in the same package [Doc: JLS 25 §8.1.6](https://docs.oracle.com/javase/specs/jls/se25/html/jls-8.html#jls-8.1.6). The reason is that the sealed class and its subclasses refer to each other in a cycle, `permits` one way and `extends` the other, and classes in different modules cannot; the JLS adds that "a sealed class hierarchy should always be declared within a single maintenance domain" [Doc: JLS 25 §8.1.6](https://docs.oracle.com/javase/specs/jls/se25/html/jls-8.html#jls-8.1.6). In the lab, a `Shape` in package `a` that permits `b.Circle` fails on the class path with `compiler.err.class.in.unnamed.module.cant.extend.sealed.in.diff.package`, and the same pair in one package compiles [Lab: SealedRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s03/SealedRulesTest.java). Permitted subclasses do not need the sealed type's accessibility: a public sealed interface may permit only a package-private class, which leaves the type usable everywhere and implementable nowhere else [Doc: JEP 409](https://openjdk.org/jeps/409).

**Leaving out `permits`.** When every subclass is in the same compilation unit, the clause may be omitted, and the permitted subclasses are then the classes in that file that have a **canonical name** (a fully qualified name, which local and anonymous classes lack) and directly extend the sealed type. A sealed class with no `permits` and no such subclass is an error [Doc: JLS 25 §8.1.6](https://docs.oracle.com/javase/specs/jls/se25/html/jls-8.html#jls-8.1.6). In the lab, `sealed interface Shape {}` followed by two records in the same source compiles, and the class file lists both records [Lab: SealedRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s03/SealedRulesTest.java) [Lab: SealedRuntimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s03/SealedRuntimeTest.java).

**`non-sealed` reopens one branch.** A class with a sealed direct supertype "is freely extensible if and only if it is declared `non-sealed`" [Doc: JLS 25 §8.1.1.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-8.html#jls-8.1.1.2), and "a sealed class cannot prevent its permitted subclasses from doing this" [Doc: JEP 409](https://openjdk.org/jeps/409). Below that class nothing is sealed any more, which is why a subclass of a `non-sealed` class cannot itself be declared `non-sealed` (the table above). The guarantee that survives is the one that matters for exhaustiveness: every instance of an unknown subclass is still an instance of the `non-sealed` class, so code that tests for each permitted type "remains exhaustive" [Doc: JEP 409](https://openjdk.org/jeps/409). In the lab, a `PartnerWallet` record declared in a test file, and an anonymous `Wallet`, both reach the `case Wallet` branch of the fee switch, and neither appears in `Payment.class.getPermittedSubclasses()` [Lab: PaymentFeesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s03/PaymentFeesTest.java).

**Where the compiler uses the list.** Two places. First, `switch` exhaustiveness: a set of cases covers an abstract sealed class or a sealed interface when it covers every permitted direct subtype, and then "a `default` label is permitted, but not required" [Doc: JLS 25 §14.11.1.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.11.1.1). The rule says *abstract*: a concrete sealed class can have instances of its own, so cases for its subclasses do not cover it. In the lab, a switch with cases for `Circle` and `Square` compiles over `abstract sealed class Shape` and fails with `compiler.err.not.exhaustive` over the same class without `abstract` [Lab: SealedRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s03/SealedRulesTest.java). Second, casts and `instanceof`: Java normally allows a cast from a non-final class to any interface, because some future subclass might implement it, but a sealed class whose permitted subclasses are all final and do not implement the interface can never be one, so JEP 409 changed narrowing reference conversion to reject it [Doc: JEP 409](https://openjdk.org/jeps/409). In the lab, `shape instanceof Audited` and `(Audited) shape` both fail with `compiler.err.prob.found.req` (inconvertible types), and compile again as soon as one permitted subclass is `non-sealed` [Lab: SealedRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s03/SealedRulesTest.java). Patterns themselves are [§4](#4-pattern-matching-instanceof-record-patterns-and-unnamed-patterns)'s topic, and the full exhaustiveness rules with record patterns are [§5](#5-pattern-matching-for-switch-guards-dominance-null-and-exhaustiveness)'s.

**What the class file records.** There is no `ACC_SEALED` flag. A sealed class or interface is marked by a `PermittedSubclasses` attribute that lists its permitted direct subtypes, and a class file may have that attribute or the `ACC_FINAL` flag, never both [Doc: JVMS 25 §4.7.31](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-4.html#jvms-4.7.31). The list is written out even when `javac` inferred it, and "the class file of a permitted subclass carries no new attributes" [Doc: JEP 409](https://openjdk.org/jeps/409). The lab reads the bytes with the Class-File API: the inferred `Shape` carries `PermittedSubclasses` with `Circle` and `Square` and no `ACC_FINAL`, and the record `Circle` has `ACC_FINAL` and no such attribute [Lab: SealedRuntimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s03/SealedRuntimeTest.java).

**What the JVM enforces.** When the JVM derives a class from its class file, it resolves the direct superclass and the direct superinterfaces. If one of them has a `PermittedSubclasses` attribute, derivation throws `IncompatibleClassChangeError` when the new class is in a different run-time module, when it is not public and in a different run-time package, or when no entry of the list names it [Doc: JVMS 25 §5.3.5](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-5.html#jvms-5.3.5). The check is by name, and it runs when the subclass is defined: the JVM "is not required to perform exhaustiveness checks" on the switches that use the hierarchy [Doc: JLS 25 §13.4.2.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-13.html#jls-13.4.2.1). The lab compiles `Rogue extends Base` against an open `Base`, then loads that binary next to a `Base` recompiled as `sealed … permits Known`; HotSpot refuses it with `IncompatibleClassChangeError: Failed listed permitted subclass check: class Rogue is not a permitted subclass of Base`. Loading the old binary of `Known` next to a `Base` that no longer permits it fails the same way [Lab: SealedRuntimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s03/SealedRuntimeTest.java). This is what makes sealing a guarantee and not a compiler convention: bytecode that `javac` never saw is checked too.

**Reflection.** Java 17 added `Class.isSealed()` and `Class.getPermittedSubclasses()`. For a type that is not sealed the second returns `null`; for a sealed one it returns the permitted subtypes in an unspecified order, and silently leaves out any it cannot load [Doc: Java 25 API, Class.getPermittedSubclasses](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Class.html#getPermittedSubclasses()) [Doc: Java 25 API, Class.isSealed](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Class.html#isSealed()). In the lab, `Payment` lists `Card`, `BankTransfer` and `Wallet`, while `Wallet` and `String` return `null` [Lab: SealedRuntimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s03/SealedRuntimeTest.java).

**Algebraic data types.** JEP 409 calls the combination of records and sealed types **algebraic data types**: "record classes allow us to express product types, and sealed classes allow us to express sum types" [Doc: JEP 409](https://openjdk.org/jeps/409). A product type is "this field and that field" (a `Card` has a number and an amount); a sum type is "this kind or that kind" (a `Payment` is a card or a transfer or a wallet). An enum is the special case of a sum whose alternatives are single fixed values. Before sealed types, the way to get "handle every kind, checked by the compiler" was the **Visitor** pattern: an `accept(visitor)` method on each class and a visitor interface with one `visit` method per class, so adding a class forces a new `visit` method that every visitor must implement (double dispatch: the call is resolved on the payment's type, then on the visitor's). With a sealed hierarchy, each operation is a plain method with an exhaustive `switch`, and the hierarchy needs no `accept` methods. The trade-off does not disappear, it moves. Adding an operation is now one new method; adding a kind breaks every switch over the type until it handles the kind, which is the point when the set of kinds is the domain's, and a burden when outside code should add kinds. A visitor still fits when the hierarchy predates sealing or lives in a library that cannot change, and a polymorphic method on each class still fits when the behavior belongs to the data and the set of kinds should stay open. [Q07.08](#q07-08) works the design.

### Code

The approach: close `Payment` to the three kinds the business accepts, keep one deliberate extension point for partner wallets, and price each kind in a `switch` with no `default`, so that a new kind is a compile error at every place that has to handle it.

1. Declare `Payment` as a `sealed` interface and list its three direct subtypes.
2. Make the two kinds the library owns records, which are implicitly final.
3. Declare `Wallet` as a `non-sealed` interface, the one branch partners may implement.
4. Return a `switch` over `Payment` with one case per permitted subtype and no `default`.

```java
// Excerpt of labs/java-language/src/main/java/dev/interview/javalanguage/m07/s03/Payment.java
public sealed interface Payment permits Card, BankTransfer, Wallet {

    long amountCents();
}
```

```java
// Excerpt of labs/java-language/src/main/java/dev/interview/javalanguage/m07/s03/Card.java
public record Card(String last4, long amountCents) implements Payment {}
```

`BankTransfer` is the same one-line record with an `iban` component.

```java
// Excerpt of labs/java-language/src/main/java/dev/interview/javalanguage/m07/s03/Wallet.java
public non-sealed interface Wallet extends Payment {

    String provider();
}
```

```java
// Excerpt of labs/java-language/src/main/java/dev/interview/javalanguage/m07/s03/PaymentFees.java
    public static long feeCents(Payment payment) {
        return switch (payment) {
            case Card card -> CARD_FIXED_CENTS + card.amountCents() * CARD_BASIS_POINTS / 10_000;
            case BankTransfer _ -> BANK_TRANSFER_CENTS;
            case Wallet wallet -> wallet.amountCents() * WALLET_BASIS_POINTS / 10_000;
        };
    }
```

`case Card card` is a type pattern that tests the type and binds the variable in one step, and `_` is an unnamed pattern for a case that does not need the value; [§4](#4-pattern-matching-instanceof-record-patterns-and-unnamed-patterns) teaches both. In the lab a 100.00 card payment costs 320 cents (30 fixed plus 2.9 %), a transfer 50, and a partner wallet 150 [Lab: PaymentFeesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s03/PaymentFeesTest.java). If a fourth record is added to the `permits` list, this method stops compiling with `compiler.err.not.exhaustive`; the same change to an `instanceof` chain compiles [Lab: SealedRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s03/SealedRulesTest.java).

#### Legacy

Before Java 17 the same dispatch was a chain of type tests and casts. `javac` cannot tell whether the chain covers every subtype, so the final `throw` is the only place a forgotten type shows up, and it shows up at run time:

```java
// Excerpt of labs/java-language/src/main/java/dev/interview/javalanguage/m07/s03/LegacyPaymentFees.java
    public static long feeCents(Payment payment) {
        if (payment instanceof Card) {
            Card card = (Card) payment;
            return PaymentFees.CARD_FIXED_CENTS + card.amountCents() * PaymentFees.CARD_BASIS_POINTS / 10_000;
        }
        if (payment instanceof BankTransfer) {
            return PaymentFees.BANK_TRANSFER_CENTS;
        }
        if (payment instanceof Wallet) {
            return payment.amountCents() * PaymentFees.WALLET_BASIS_POINTS / 10_000;
        }
        throw new IllegalArgumentException(
                "unknown payment type " + payment.getClass().getName());
    }
```

The lab checks that both methods agree on four payments [Lab: PaymentFeesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s03/PaymentFeesTest.java). Migrating means sealing the root type first, then replacing each chain with a `switch` and deleting its `throw`.

### Failure modes and operations

Sealing is checked when code compiles and when classes are loaded, so load, timeouts and contention play no part. The failures are about changing a hierarchy that other code was compiled against, and about code that generates subclasses at run time:
- **A library seals a type its users extended.** Their existing binaries fail with `IncompatibleClassChangeError` when the JVM loads the old subclass, not when the new library JAR is deployed; the JLS calls the change "not recommended for widely distributed classes" [Doc: JLS 25 §13.4.2.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-13.html#jls-13.4.2.1). The message names the class and the sealed type ("class Rogue is not a permitted subclass of Base"), so the stack trace is enough to diagnose it [Lab: SealedRuntimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s03/SealedRuntimeTest.java). Changing a `final` class to `sealed` is safe; turning an open one sealed is a major-version change.
- **A permitted subclass is removed.** Its old binary, if any is still on the class path, now fails to load with the same error [Doc: JLS 25 §13.4.2.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-13.html#jls-13.4.2.1) [Lab: SealedRuntimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s03/SealedRuntimeTest.java).
- **A permitted subclass is added.** This is binary compatible, so every client still links, but a `switch` compiled against the old list throws `MatchException` when it meets the new type; the JLS calls this a "migration incompatible change" [Doc: JLS 25 §13.4.2.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-13.html#jls-13.4.2.1). It is the sealed version of [§2](#2-var-and-switch-expressions)'s enum failure; [§5](#5-pattern-matching-for-switch-guards-dominance-null-and-exhaustiveness) covers it and [Q07.13](#q07-13) works the incident.
- **A proxy needs to implement or extend a sealed type.** `java.lang.reflect.Proxy` rejects a sealed interface with `IllegalArgumentException` ("… is a sealed interface") [Src: JDK 25, java.lang.reflect.Proxy](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/reflect/Proxy.java), and any library that generates a subclass of a sealed class at run time is stopped by the JVM check above [Doc: JVMS 25 §5.3.5](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-5.html#jvms-5.3.5): in the lab, a final subclass built with the Class-File API and defined through `MethodHandles.Lookup.defineClass` fails with `IncompatibleClassChangeError` [Lab: SealedRuntimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s03/SealedRuntimeTest.java). The Framework vs language callout below shows what Spring does with each case; the observable symptom is a proxy that no longer has the type the code expects, or a proxy that cannot be built.
- **`non-sealed` added to silence the compiler.** A developer who gets `compiler.err.non.sealed.sealed.or.final.expected` and writes `non-sealed` to make it go away has reopened that branch for good: the compiler's exhaustiveness check now ends at that type, so a new kind under it is invisible to every `switch` [Doc: JEP 409](https://openjdk.org/jeps/409). Choose `final` unless the branch is meant to be an extension point.

> [!NOTE]
> **Framework vs language.** *The language and the JVM:* `javac` checks the `permits` list and the modifiers, and the JVM checks every class it defines against the `PermittedSubclasses` attribute of its direct supertypes, whoever generated the bytes [Doc: JVMS 25 §5.3.5](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-5.html#jvms-5.3.5). *The JDK library:* `Proxy.newProxyInstance` refuses a sealed interface [Src: JDK 25, java.lang.reflect.Proxy](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/reflect/Proxy.java). *Spring AOP 7.0.10* builds its proxies on top of both and reacts in two different ways. For an interface-based (JDK) proxy it silently leaves sealed interfaces out ("Only non-sealed interfaces are actually eligible for JDK proxying") [Src: spring-aop 7.0.10, AopProxyUtils](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-aop/src/main/java/org/springframework/aop/framework/AopProxyUtils.java): in the lab, a `ProxyFactory` told to proxy `Payment` for a `Card` target returns a proxy that is a `SpringProxy` but not a `Payment`, and the public helper `AopProxyUtils.completeJdkProxyInterfaces(Payment.class)` throws "… must be a non-sealed interface" [Lab: SealedRuntimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s03/SealedRuntimeTest.java). For a class-based (CGLIB) proxy of a concrete sealed class (a subclass Spring generates at run time with the CGLIB bytecode library, so that it can intercept calls; [16](16-spring-aop-and-proxies.md) teaches both proxy kinds), the JVM rejects the generated subclass, as it rejects any subclass defined at run time through `MethodHandles.Lookup.defineClass` (the lab defines one and gets `IncompatibleClassChangeError`), which is the API Spring tries first; Spring's class-definition code catches that `LinkageError`, falls back to `ClassLoader.defineClass`, and reports the fallback's failure instead [Src: spring-core 7.0.10, ReflectUtils](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-core/src/main/java/org/springframework/cglib/core/ReflectUtils.java). In the lab the result is an `AopConfigException` ("Could not generate CGLIB subclass … Common causes of this problem include using a final class or a non-visible class") whose root cause is an `InaccessibleObjectException` suggesting `--add-opens`, with no `IncompatibleClassChangeError` anywhere in the chain, while the same proxy over a non-sealed class works [Lab: SealedRuntimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s03/SealedRuntimeTest.java). So `--add-opens` is the wrong fix; check `isSealed()` on the target class. How Spring decides between the two proxy kinds is [16](16-spring-aop-and-proxies.md)'s topic, and Hibernate's lazy-loading proxies, which also subclass entities, are [23](23-jpa-hibernate-fundamentals.md)'s.

> [!NOTE]
> **Version notes.** Java 15: sealed classes as a preview [Doc: JEP 360](https://openjdk.org/jeps/360). Java 16: second preview [Doc: JEP 397](https://openjdk.org/jeps/397). Java 17: sealed classes and interfaces final, with `Class.isSealed` and `Class.getPermittedSubclasses` [Final since Java 17, JEP 409] [Doc: JEP 409](https://openjdk.org/jeps/409) [Doc: Java 25 API, Class.isSealed](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Class.html#isSealed()). Java 21: pattern matching for `switch` final, so exhaustive switches over sealed types without `default` are available in an LTS release [Doc: JEP 441](https://openjdk.org/jeps/441). On Java 8 and 11, the closest substitutes are a `final` class or a package-private constructor [Doc: JEP 409](https://openjdk.org/jeps/409).

### Best practices and anti-patterns

- Seal a type when its subtypes are a fixed list that belongs to the domain (payment kinds, command results, AST nodes), because the compiler then checks every `switch` over it, and the JVM keeps the list closed at run time [Doc: JLS 25 §14.11.1.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.11.1.1) [Doc: JVMS 25 §5.3.5](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-5.html#jvms-5.3.5).
- Make the root an interface or an `abstract` sealed class, because only those are covered by their permitted subtypes; a concrete sealed class needs a case for itself in every exhaustive `switch` [Lab: SealedRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s03/SealedRulesTest.java).
- Use records for the leaves, because they are final with no extra keyword and give each kind its data, `equals` and `hashCode` ([02 §6](02-java-equality-immutability-records.md#6-records)).
- Write `permits` explicitly once the subtypes live in separate files, because the list then documents the hierarchy at its root, and omit it only for small hierarchies kept in one file [Doc: JEP 409](https://openjdk.org/jeps/409).
- Default to `final` for permitted subclasses and use `non-sealed` only for a deliberate extension point, because `non-sealed` cannot be taken back without breaking the binaries of whoever extended it [Doc: JLS 25 §13.4.2.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-13.html#jls-13.4.2.1), and it ends the compiler's exhaustiveness knowledge at that type [Doc: JEP 409](https://openjdk.org/jeps/409).
- Do not seal a type that users of a published library already extend, except in a major version with a migration note, because their binaries fail to load [Doc: JLS 25 §13.4.2.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-13.html#jls-13.4.2.1).
- Do not put a sealed interface or a concrete sealed class behind a proxy-based framework feature (Spring AOP, or `@Transactional` on its methods, [17](17-spring-transactions.md)), because the proxy either loses the type or cannot be built (the Framework vs language callout above); put the advice on a service that takes the sealed type as a parameter.
- **Security:** Seal or finalize a type whose instances other code trusts (a validated amount, a permission, a token), because an open type lets any class on the class path subclass it and override its accessors, and sealing is enforced by the JVM for every class it defines, not only by `javac` [Doc: JVMS 25 §5.3.5](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-5.html#jvms-5.3.5). A `non-sealed` branch gives that protection up below it.

### Misconceptions and traps

- *"`sealed` is the same as `final`."* A `final` class has no subclasses; a sealed class has exactly the listed ones. JEP 409 describes `final` as "conceptually equivalent to `sealed` plus a `permits` clause which specifies nothing", and the class file shows the difference: `ACC_FINAL` or a `PermittedSubclasses` attribute, never both [Doc: JEP 409](https://openjdk.org/jeps/409) [Doc: JVMS 25 §4.7.31](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-4.html#jvms-4.7.31). The confusion comes from both being "you cannot extend this" to an outsider.
- *"Sealed types must be in one file."* Only an omitted `permits` requires that. With `permits`, the subtypes may be in other files and, in a named module, other packages; on the class path they must share the package [Doc: JLS 25 §8.1.6](https://docs.oracle.com/javase/specs/jls/se25/html/jls-8.html#jls-8.1.6) [Lab: SealedRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s03/SealedRulesTest.java). Most examples put everything in one file, which is where the belief comes from.
- *"`permits` is optional."* Only when every permitted subclass is in the same compilation unit; otherwise there is nothing to infer from, and `sealed interface Shape {}` alone fails with `compiler.err.sealed.class.must.have.subclasses` [Doc: JLS 25 §8.1.6](https://docs.oracle.com/javase/specs/jls/se25/html/jls-8.html#jls-8.1.6) [Lab: SealedRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s03/SealedRulesTest.java). The myth comes from one-file examples, where the compiler infers the list and the clause can be dropped; the rule only shows once the subtypes move to their own files.
- *"Enums cannot implement sealed interfaces."* They can, with no modifier, because an enum is implicitly final or implicitly sealed [Doc: JLS 25 §8.1.1.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-8.html#jls-8.1.1.2) [Lab: SealedRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s03/SealedRulesTest.java). The myth mixes up two facts: an enum cannot be extended, and a permitted subclass must declare how it continues the sealing; enums satisfy the second implicitly.
- *"`non-sealed` opens the whole hierarchy."* It opens only its own branch; the sealed root still has exactly its listed subtypes, and a `switch` with one case per subtype stays exhaustive [Doc: JEP 409](https://openjdk.org/jeps/409) [Lab: PaymentFeesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s03/PaymentFeesTest.java). The myth comes from reading `non-sealed` as the opposite of `sealed` for the whole type tree, when it is a modifier on one class that says only how that class continues the sealing.
- *"`getPermittedSubclasses()` returns an empty array for a class that is not sealed."* It returns `null`; an empty array means a sealed type none of whose permitted subclasses could be loaded [Doc: Java 25 API, Class.getPermittedSubclasses](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Class.html#getPermittedSubclasses()) [Lab: SealedRuntimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s03/SealedRuntimeTest.java). The JEP 409 text still says "an empty array if the class is not sealed", so readers of the JEP learn the wrong contract [Doc: JEP 409](https://openjdk.org/jeps/409).
- *"Sealing is a compiler check, so bytecode tools can get around it."* The JVM checks every class it defines against the permitted list, which is why the lab's stale `Rogue` binary and Spring's CGLIB subclass both fail [Doc: JVMS 25 §5.3.5](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-5.html#jvms-5.3.5) [Lab: SealedRuntimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s03/SealedRuntimeTest.java). It is half true for exhaustiveness: the JVM does not check switches, so a newly added subtype reaches old code as a `MatchException` [Doc: JLS 25 §13.4.2.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-13.html#jls-13.4.2.1). The myth comes from other `javac` rules that the JVM does not repeat: generic type arguments are erased [Doc: JLS 25 §4.6](https://docs.oracle.com/javase/specs/jls/se25/html/jls-4.html#jls-4.6), and the rules on which checked exceptions a method may throw "are not enforced in the Java Virtual Machine; they are enforced only at compile time" [Doc: JVMS 25 §4.7.5](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-4.html#jvms-4.7.5), so sealing is assumed to work the same way.

Questions that drill this section: [Q07.06](#q07-06), [Q07.07](#q07-07), [Q07.08](#q07-08), and [Ex07.2](#ex07-2) for a sealed hierarchy built end to end.

## 4. Pattern matching: `instanceof`, record patterns and unnamed patterns
### The problem it solves

An order service reads events from a message bus. The JSON library deserializes each message into one of several record types, and the handler gets it typed as `Object`. To route an order to a warehouse, the handler needs the shipping country, three levels down: `Order` → `Customer` → `Address` → `countryCode`. Before Java 16 that took a type test, a cast and a `null` check per level. JEP 394 calls the first two steps "tedious" and points out that repeating the type name "provides opportunities for errors to creep unnoticed into programs" [Doc: JEP 394](https://openjdk.org/jeps/394). One version of this handler tested `payload instanceof Order` and then cast `(Order) event` (a different variable, copied from the method above), which compiled and threw `ClassCastException` for the first refund event. Another forgot the `null` check on `customer()` and threw `NullPointerException` for guest checkouts. Neither the compiler nor the code review caught either mistake, because the test, the cast and the extraction were three separate statements that nothing tied together. Pattern matching makes them one construct: the compiler checks that the test and the extraction agree, and the extracted variables exist only where the test succeeded.

### Mental model

A **pattern** is a stencil held against a value. If the value fits, the holes of the stencil pick up pieces of it and give them names, called **pattern variables** or **bindings**; if it does not fit, nothing is picked up and the names do not exist. A **type pattern** (`String text`) has one hole that takes the whole value; a **record pattern** (`Address(var city, String country)`) has one hole per record component, and each hole can hold a smaller stencil, so one pattern can describe a whole object graph. The compiler tracks where the stencil is known to have fit and lets you use the names only there.

```mermaid
flowchart TD
    A["payload"] --> B{"an Order? (null: no)"}
    B -- no --> X["no match, nothing bound"]
    B -- yes --> C["call id(): var _ takes anything"]
    C --> D["call customer()"]
    D --> E{"a Customer? (null: no)"}
    E -- no --> X
    E -- yes --> F["call name(), then address()"]
    F --> G{"an Address? (null: no)"}
    G -- no --> X
    G -- yes --> H["call city(), then countryCode()"]
    H --> I["String country: total, so null fits too"]
    I --> J["call totalCents()"]
    J --> K["match: country bound"]
    C -.->|"an accessor throws"| M["MatchException, cause = that exception"]
```

What to notice: matching a record pattern calls the record's accessors, one per component, from left to right, and stops at the first component that does not fit. A record whose accessor is overridden runs that code during matching, and if it throws, the match fails with a `MatchException`. A nested record pattern never fits `null`, but a nested type pattern whose type covers the whole component type does.

### How it actually works

**Type patterns and the binding.** Since Java 16, the right operand of `instanceof` may be a pattern instead of a type: `obj instanceof String s` tests whether `obj` is a `String` and, if it is, initializes `s` with `obj` cast to `String` [Doc: JEP 394](https://openjdk.org/jeps/394) [Doc: JLS 25 §15.20.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-15.html#jls-15.20.2). The pattern must be applicable to the operand's type, which means a cast from one to the other must be possible; a test that can never succeed is a compile-time error, as it already was for plain `instanceof`. In the lab, `Integer o` tested against `String s`, and `List<Integer>` against `ArrayList<String> a`, both fail with `compiler.err.prob.found.req`, while `ArrayList<Integer> a` compiles because that cast is checked [Lab: PatternScopeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s04/PatternScopeTest.java). A pattern variable is an ordinary local variable apart from its scope: it can be assigned unless declared `final`, and it may shadow a field [Doc: JEP 394](https://openjdk.org/jeps/394), but it may not shadow another local variable [Doc: JLS 25 §6.3.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-6.html#jls-6.3.1). The lab compiles `s = s.strip()` on a binding, rejects the same assignment on `final String s` with `compiler.err.cant.assign.val.to.var`, and rejects a binding named like a local with `compiler.err.already.defined` [Lab: PatternScopeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s04/PatternScopeTest.java). A top-level type pattern must name a reference type and cannot use `var` (`compiler.err.restricted.type.not.allowed.here` in the lab) [Doc: JLS 25 §14.30.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.30.1) [Lab: PatternScopeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s04/PatternScopeTest.java).

**`null` never matches at the top level.** If the operand is `null`, `instanceof` with a pattern is `false` and no pattern variable is initialized, exactly like the type-comparison form [Doc: JLS 25 §15.20.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-15.html#jls-15.20.2). That is why the pattern form needs no separate `null` check before it. In the lab, `null instanceof String s && s.isEmpty()` is `false` without a `NullPointerException`, because the right side never runs [Lab: PatternScopeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s04/PatternScopeTest.java).

**Flow scoping: where a binding exists.** A pattern variable is in scope only where the compiler can prove the match succeeded, which JEP 394 sums up as "a pattern variable is in scope where it has definitely matched" [Doc: JEP 394](https://openjdk.org/jeps/394). The JLS defines it with rules shaped like definite assignment (**definite assignment** is the compile-time check that a local is assigned before it is read; [Q01.11](01-java-oop-fundamentals.md#q01-11) owns it): an expression *introduces* a variable "when true" or "when false", and each operator and statement passes that on [Doc: JLS 25 §6.3.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-6.html#jls-6.3.1) [Doc: JLS 25 §6.3.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-6.html#jls-6.3.2):
- `a instanceof T t` introduces `t` when true; `!e` swaps true and false.
- In `a && b`, a variable introduced by `a` when true is in scope in `b`; in `a || b`, a variable introduced by `a` when *false* is in scope in `b`. So `o instanceof String s || s.isEmpty()` does not compile, and `!(o instanceof String s) || s.isEmpty()` does.
- In `a ? b : c`, a variable introduced by `a` when true is in scope in `b`, and one introduced when false is in scope in `c`.
- In `if (e) S else T`, variables introduced by `e` when true are in scope in `S`, and those introduced when false in `T`. After the whole `if`, a variable is in scope only if one branch cannot complete normally: `if (!(o instanceof String s)) return 0;` puts `s` in scope for the rest of the block.
- `while (!(o instanceof String s)) { … }` puts `s` in scope after the loop, but only if the body contains no reachable `break` for that loop, because a `break` leaves the loop without a match.

The lab compiles each case: the early return, the ternary, the negated `||` and the loop without `break` compile; using the binding after `||`, in the `else` branch, after an `if` that can complete normally, or after a loop that can `break` fails with `compiler.err.cant.resolve.location` [Lab: PatternScopeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s04/PatternScopeTest.java). Flow scoping is also what lets two consecutive `if` statements both declare `s`: the first binding is out of scope by the second statement. JEP 394 explains the alternative it rejected: if a binding were in scope for the whole block, it would be "poisoned" after a failed match (in scope but unassigned), and every test would need a new name [Doc: JEP 394](https://openjdk.org/jeps/394). The opposite case is still an error: the same name declared on both sides of `&&` or `||` gives `compiler.err.match.binding.exists`, because the code after it could not tell which declaration it means [Doc: JLS 25 §6.3.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-6.html#jls-6.3.1) [Lab: PatternScopeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s04/PatternScopeTest.java).

**What the compiler generates for a type pattern.** Nothing new. The lab compiles `if (o instanceof String s) return s.length();` and the Java 8 idiom with a separate cast into the same class and compares the two methods instruction by instruction: both are `instanceof`, a branch, `checkcast` and a store, with no `invokedynamic` (the bytecode instruction that asks a bootstrap method at run time how to perform a call, which is how lambdas are compiled, [05 §2](05-java-lambdas-streams-optional.md#2-how-lambdas-compile-and-capture-invokedynamic-and-effectively-final)) and no helper call [Lab: PatternScopeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s04/PatternScopeTest.java). A type pattern changes what the compiler checks, not what the JVM runs, so it costs nothing at run time.

**Record patterns.** Since Java 21 a pattern can also be a **record pattern**: a record class name followed by one component pattern per record component, as in `Point(int x, int y)` [Doc: JEP 440](https://openjdk.org/jeps/440). A value matches when it is an instance of the record class and each component value matches its component pattern; the component values are obtained "by invoking the accessor method" of each component, and the variables are initialized "only if all the patterns in the list match" [Doc: JLS 25 §14.30.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.30.2). Component patterns nest, so `Order(var _, Customer(var _, Address(var _, String country)), var _)` tests three types and extracts one field in a single expression. The names do not need to match the component names, the number of component patterns must equal the number of components, and only record classes can be deconstructed: the lab gets `compiler.err.incorrect.number.of.nested.patterns` for `B(int a)` against a two-component record, `compiler.err.deconstruction.pattern.only.records` for a plain class, and `compiler.err.match.binding.exists` for the same name used twice in one pattern [Doc: JLS 25 §14.30.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.30.1) [Lab: RecordPatternTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s04/RecordPatternTest.java). Records themselves (the canonical constructor, the accessors, `equals`) are [02 §6](02-java-equality-immutability-records.md#6-records)'s topic.

**Accessors run during matching.** In the lab, a record whose overridden accessors append to a log shows that matching `Traced(var _, String a, String b)` calls `first()` and then `second()`, that a failed match on the first component never calls `second()`, and that a plain type pattern `Traced t` calls no accessor at all [Lab: RecordPatternTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s04/RecordPatternTest.java). If an accessor throws, "pattern matching completes abruptly by throwing a `MatchException`" whose cause is the accessor's exception [Doc: JLS 25 §14.30.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.30.2). The lab confirms it with an accessor that throws `IllegalStateException`, for `Fragile(String v)`, for `Fragile(var _)` and for the bare `_`: a component that is ignored is still read [Lab: RecordPatternTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s04/RecordPatternTest.java) [Lab: UnnamedVariablesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s04/UnnamedVariablesTest.java). The compiled form explains both observations: `javac` emits `instanceof` and `checkcast` for the record type, then for each component an `invokevirtual` of its accessor followed by that component's test, and it covers each accessor call with an exception-table entry for `Throwable` whose handler constructs a `MatchException` around the caught exception. Again there is no `invokedynamic` [Lab: RecordPatternTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s04/RecordPatternTest.java). The `invokedynamic` belongs to pattern `switch`, [§5](#5-pattern-matching-for-switch-guards-dominance-null-and-exhaustiveness)'s topic.

**`null` inside a record pattern.** Three rules decide what a `null` component does [Doc: JLS 25 §14.30.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.30.2) [Doc: JLS 25 §14.30.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.30.3):
- "The null reference does not match a record pattern", nested or not. So `Order(var _, Customer(…), var _)` does not match an order whose `customer()` is `null`.
- A nested type pattern matches `null` when it is **unconditional** for the component's type, meaning every value of that type matches it (the JLS calls such a nested pattern *null-matching*; this guide also says the pattern is **total** for the type). `String country` is total for a `String` component, so a `null` country matches and `country` is `null`. `String s` against an `Object` component is not total, so a `null` `Object` component does not match it.
- `var x` and `_` in a component take the component's type, so they are always total and always match `null`.

In the lab, `Box<String>(String s)` and `Box(var s)` match a box holding `null`, `Box(String s)` on a `Box<Object>` holding `null` does not, a `null` box matches no record pattern, and `OrderCountry` returns empty for a missing customer and for a missing country [Lab: RecordPatternTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s04/RecordPatternTest.java). One way to remember the rule: for an unconditional pattern, JLS §14.30.3 says the run-time "testing aspect of pattern matching could be elided", so the component is bound as it is, `null` included [Doc: JLS 25 §14.30.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.30.3). The practical consequence is that a nested binding can be `null` even though the pattern matched.

**`var` and generic inference.** `var` is allowed only directly inside a record pattern, where its type is the component's type [Doc: JLS 25 §14.30.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.30.1). A record pattern that names a generic record without type arguments has them inferred, nested patterns included: against a `Box<Box<String>>`, `Box(Box(var s))` is inferred as `Box<Box<String>>(Box<String>(var s))` [Doc: JEP 440](https://openjdk.org/jeps/440). In the lab, `s.length()` compiles on that binding and returning `s` as an `Integer` fails with `compiler.err.prob.found.req`, so `s` really is a `String` [Lab: RecordPatternTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s04/RecordPatternTest.java). Type patterns do not infer: "the type pattern `List l` is always treated as a raw type pattern" [Doc: JEP 440](https://openjdk.org/jeps/440). Generic inference itself is [03](03-java-generics.md)'s topic.

**Unnamed variables and patterns.** Since Java 22 an underscore stands in for a name that the code must declare but never uses [Doc: JEP 456](https://openjdk.org/jeps/456). It appears in three forms:
- An **unnamed variable** in a local variable declaration, a try-with-resources resource, the header of a basic or enhanced `for`, a `catch` parameter or a lambda parameter. "Declaring an unnamed variable does not place a name in scope", so it cannot be read or written, several can share one block, and a local or resource declared with `_` needs an initializer [Doc: JEP 456](https://openjdk.org/jeps/456).
- An **unnamed pattern variable** in a type pattern: `case BankTransfer _` in [§3](#3-sealed-classes-and-interfaces)'s fee switch, or `String _` inside a record pattern.
- The **unnamed pattern** (the JLS calls it the *match-all pattern*), a bare `_` that "can only appear directly in the component pattern list of a record pattern" and is equivalent to `var _` [Doc: JLS 25 §14.30.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.30.1).

`_` is not allowed for fields or method parameters; JEP 456 lists both as non-goals, because fields carry state across methods and an unnamed parameter would complicate overriding and Javadoc [Doc: JEP 456](https://openjdk.org/jeps/456). In the lab, reading `_`, declaring a field or a parameter named `_`, and `o instanceof _` all fail with `compiler.err.use.of.underscore.not.allowed.non.variable`, and `int _;` without an initializer fails with `compiler.err.expected` [Lab: UnnamedVariablesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s04/UnnamedVariablesTest.java). The keyword history is [01 §3](01-java-oop-fundamentals.md#3-lexical-structure-operators-and-control-flow)'s: `_` was an identifier until Java 8, which warned, and an error from Java 9 [Doc: JEP 456](https://openjdk.org/jeps/456). The lab reproduces each step with the JDK 25 compiler: `--release 8` compiles `int _ = 1;` with `compiler.warn.underscore.as.identifier`, `--release 21` rejects it as a feature not supported before 22, and `--release 22` compiles it as an unnamed variable [Lab: UnnamedVariablesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s04/UnnamedVariablesTest.java). JEP 456 also allows several patterns in one `case` label, which is [§5](#5-pattern-matching-for-switch-guards-dominance-null-and-exhaustiveness)'s.

**Patterns in `equals`.** JEP 394 uses `equals` as its showcase: `return o instanceof Point other && x == other.x && y == other.y;` replaces a test, a cast and a separate return [Doc: JEP 394](https://openjdk.org/jeps/394). The pattern changes nothing about the `instanceof` versus `getClass()` choice and its symmetry trap, which [02 §3](02-java-equality-immutability-records.md#3-equality-across-a-class-hierarchy) and [Q02.09](02-java-equality-immutability-records.md#q02-09) cover.

### Code

The approach: read the shipping country from a payload of unknown type with one nested record pattern, so the type tests, the casts and the `null` checks for `Order`, `Customer` and `Address` are one expression the compiler checks; and use `_` wherever a declaration is required but its value is not.

1. Return early when the payload is not a `String`, so the binding is in scope for the rest of the method.
2. Combine a type pattern with a condition through `&&`, where the binding is already in scope.
3. Deconstruct `Order`, `Customer` and `Address` in one record pattern, ignoring every component except the country.
4. Wrap the country with `Optional.ofNullable`, because the nested `String country` is total and matches `null`.
5. Use unnamed variables for a parse result, a caught exception, a loop variable and a lambda parameter that the code never reads.

```java
// Excerpt of labs/java-language/src/main/java/dev/interview/javalanguage/m07/s04/PayloadChecks.java
    public static int textLength(Object payload) {
        if (!(payload instanceof String text)) {
            return 0;
        }
        return text.strip().length();
    }

    public static boolean isLongText(Object payload) {
        return payload instanceof String text && text.length() > LONG_TEXT_LENGTH;
    }
```

In the lab, `textLength("  hello ")` is 5, and `textLength(42)` and `textLength(null)` are 0 [Lab: PatternScopeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s04/PatternScopeTest.java).

```java
// Excerpt of labs/java-language/src/main/java/dev/interview/javalanguage/m07/s04/OrderCountry.java
    public static Optional<String> countryOf(Object payload) {
        if (payload instanceof Order(var _, Customer(var _, Address(var _, String country)), var _)) {
            // String is total for the String component, so a null country matches too.
            return Optional.ofNullable(country);
        }
        return Optional.empty();
    }
```

`Order`, `Customer` and `Address` are one-line records (`Order(String id, Customer customer, long totalCents)`, `Customer(String name, Address address)`, `Address(String city, String countryCode)`). The lab writes `var _` where a bare `_` would do: palantir-java-format 2.102.0, the formatter `labs/pom.xml` runs, stops with "expected token: '_'" on a bare `_` component pattern while it accepts every other form of `_` (observed in the lab build on 2026-11-28). The bare form is compiled and run in memory instead, with the same results [Lab: UnnamedVariablesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s04/UnnamedVariablesTest.java). In the lab, the method returns `CO` for a complete order and empty for a string, `null`, a `null` customer, a `null` address and a `null` country [Lab: RecordPatternTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s04/RecordPatternTest.java). `Optional` as a return type is [05 §10](05-java-lambdas-streams-optional.md#10-optional-a-return-type-for-maybe-absent-results)'s.

```java
// Excerpt of labs/java-language/src/main/java/dev/interview/javalanguage/m07/s04/UnnamedVariables.java
    public static int countParsable(List<String> values) {
        int parsable = 0;
        for (String value : values) {
            try {
                var _ = Integer.parseInt(value);
                parsable++;
            } catch (NumberFormatException _) {
                // not a number: skipped on purpose
            }
        }
        return parsable;
    }

    public static int size(Iterable<?> items) {
        int count = 0;
        for (var _ : items) {
            count++;
        }
        return count;
    }

    public static Map<String, Integer> zeroCounters(List<String> keys) {
        return keys.stream().collect(Collectors.toMap(Function.identity(), _ -> 0));
    }
```

In the lab, `countParsable` counts 2 of `"1"`, `"x"`, `"42"` and `""`, `size` counts a three-element set, and `zeroCounters` maps each key to 0 [Lab: UnnamedVariablesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s04/UnnamedVariablesTest.java).

#### Legacy

Before Java 16 the same extraction was a type test, a cast and a `null` check per level, and each cast repeated a type name the test had already checked:

```java
// Excerpt of labs/java-language/src/main/java/dev/interview/javalanguage/m07/s04/LegacyOrderCountry.java
    public static Optional<String> countryOf(Object payload) {
        if (!(payload instanceof Order)) {
            return Optional.empty();
        }
        Customer customer = ((Order) payload).customer();
        if (customer == null || customer.address() == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(customer.address().countryCode());
    }
```

The lab checks that both versions agree on seven payloads, including `null` at each level [Lab: RecordPatternTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s04/RecordPatternTest.java). Note that the legacy code's `null` checks are written by hand and easy to drop, while the record pattern's are part of the rule that `null` does not match a record pattern.

### Failure modes and operations

Pattern matching is resolved when the code compiles, and a match runs the same bytecode a hand-written test and cast would (the lab's instruction comparison above), so load, contention and timeouts play no part. What fails at run time is the code that matching calls, and the `null` that a total pattern lets through:
- **An accessor that throws.** A record pattern calls every component's accessor, even for `var _` and `_`, and wraps any exception in `MatchException` [Doc: JLS 25 §14.30.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.30.2) [Lab: RecordPatternTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s04/RecordPatternTest.java). In a log, the stack trace therefore shows `MatchException` at the `instanceof` or `case` line and the real failure as its cause, for example an accessor that computes or validates its value; read the "Caused by" line, not the top line. `MatchException` is unchecked and `@since 21` ([06 §1](06-java-exceptions-strings-io.md#1-the-exception-hierarchy-throwable-error-checked-and-unchecked)).
- **Accessors with side effects or cost.** Each match calls the accessors again; the lab's traced record logs one call per component per match [Lab: RecordPatternTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s04/RecordPatternTest.java). An accessor that logs, counts, copies a collection or loads data runs once per pattern that reaches it, so keep accessors plain, as records intend ([02 §6](02-java-equality-immutability-records.md#6-records)).
- **A `null` that the pattern let through.** A nested total type pattern or `var` binds `null` when the component is `null` [Doc: JLS 25 §14.30.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.30.2). `Optional.of(country)` in place of `Optional.ofNullable(country)` in `OrderCountry` would throw `NullPointerException` for an address without a country, on a line where the pattern has just "matched". Validate components in the record's compact constructor, or treat nested bindings of total types as nullable.
- **Tooling that lags the language.** Formatters, linters and code generators parse source code with their own parsers, which may not know the newest syntax. The lab's formatter rejects the bare `_` component pattern that `javac` 25 accepts, and the build fails in the formatting step, not the compile step (observed with palantir-java-format 2.102.0 on 2026-11-28; see the Code note above). When a team adopts new syntax, upgrade the build plugins in the same change, and check that the release targeted by `--release` supports the feature: the lab's record pattern fails with `--release 17` and compiles with `--release 21` [Lab: RecordPatternTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s04/RecordPatternTest.java). `--release` itself is [01 §1](01-java-oop-fundamentals.md#1-how-java-runs)'s topic.

> [!NOTE]
> **Version notes.** Java 14 and 15: pattern matching for `instanceof` as a preview [Doc: JEP 305](https://openjdk.org/jeps/305) [Doc: JEP 375](https://openjdk.org/jeps/375). Java 16: final, with two refinements: pattern variables are no longer implicitly `final`, and a pattern `instanceof` whose operand type is already a subtype of the pattern type became a compile-time error [Final since Java 16, JEP 394] [Doc: JEP 394](https://openjdk.org/jeps/394). [Changed in Java 21: an always-true pattern `instanceof` compiles again]: the JLS 17 rule "If the type of the RelationalExpression is a subtype of the type of the Pattern, then a compile-time error occurs" is gone from JLS 21 and 25 [Doc: JLS 17 §15.20.2](https://docs.oracle.com/javase/specs/jls/se17/html/jls-15.html#jls-15.20.2) [Doc: JLS 21 §15.20.2](https://docs.oracle.com/javase/specs/jls/se21/html/jls-15.html#jls-15.20.2) [Doc: JLS 25 §15.20.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-15.html#jls-15.20.2); in the lab, `String o` tested against `CharSequence c` fails with `--release 17` and compiles with 21 and 25 [Lab: PatternScopeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s04/PatternScopeTest.java). Java 19 and 20: record patterns as a preview [Doc: JEP 405](https://openjdk.org/jeps/405) [Doc: JEP 432](https://openjdk.org/jeps/432). Java 21: record patterns final, with record patterns in the header of an enhanced `for` removed from the final version [Final since Java 21, JEP 440] [Doc: JEP 440](https://openjdk.org/jeps/440). Java 21: unnamed patterns and variables as a preview [Doc: JEP 443](https://openjdk.org/jeps/443). Java 22: final without change [Final since Java 22, JEP 456] [Doc: JEP 456](https://openjdk.org/jeps/456). Java 25: a component pattern with a primitive type that differs from the component's type, such as `int a` for a `long` component, is a primitive pattern [Preview in Java 25, JEP 507]; in the lab it fails with `compiler.err.preview.feature.disabled.plural` without `--enable-preview` [Doc: JEP 507](https://openjdk.org/jeps/507) [Lab: RecordPatternTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s04/RecordPatternTest.java). [§1](#1-the-release-model-cadence-lts-and-preview-features) explains why this guide does not teach preview features. On Java 8, 11 and 17 the record pattern in this section is written as the Legacy chain above.

### Best practices and anti-patterns

- Replace every `instanceof` followed by a cast of the same variable with a type pattern, because the compiler then ties the test to the cast, and a cast of the wrong variable can no longer compile and fail at run time [Doc: JEP 394](https://openjdk.org/jeps/394).
- Prefer an early return on the negated test (`if (!(o instanceof T t)) return …;`) to nesting the rest of the method inside the `if`, because flow scoping keeps `t` in scope after the `if` and the method stays flat [Doc: JLS 25 §6.3.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-6.html#jls-6.3.2).
- Use a nested record pattern when the code needs data several levels down, because one pattern replaces a type test, a cast and a `null` check per level, and the `null` checks cannot be forgotten [Doc: JLS 25 §14.30.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.30.2) [Lab: RecordPatternTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s04/RecordPatternTest.java).
- Treat a nested binding of a total type or `var` as nullable, because it matches a `null` component even though the pattern matched [Doc: JLS 25 §14.30.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.30.2); reject `null` components in the record's compact constructor when they are invalid.
- Keep accessors of records that are matched by patterns free of side effects and cheap, because every match calls them, and an exception becomes a `MatchException` [Lab: RecordPatternTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s04/RecordPatternTest.java).
- Use `_` for a `catch` parameter, a lambda parameter, a loop variable or a pattern component the code does not read, because the compiler then enforces that it is not read, and static analysis tools have no unused variable to report [Doc: JEP 456](https://openjdk.org/jeps/456).
- Do not deconstruct a record into all its components only to use one of them; use `_` or `var _` for the others, because a pattern that names every component reads as if every component mattered [Doc: JEP 456](https://openjdk.org/jeps/456).
- Do not use a pattern match to work around a missing polymorphic method on types you own; when the same `instanceof` chain appears in many places over a closed set of types, seal the type and use a `switch` ([§3](#3-sealed-classes-and-interfaces), [§5](#5-pattern-matching-for-switch-guards-dominance-null-and-exhaustiveness)), because an `instanceof` chain is never checked for completeness [Doc: JEP 409](https://openjdk.org/jeps/409).

### Misconceptions and traps

- *"Pattern matching is only syntactic sugar for a cast."* For a type pattern the bytecode is indeed the same as the cast idiom [Lab: PatternScopeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s04/PatternScopeTest.java), but the semantics are new: flow scoping lets the compiler reject a binding used where the match may have failed, record patterns add nested matching with their own `null` rules and the `MatchException` for a failing accessor, and [§5](#5-pattern-matching-for-switch-guards-dominance-null-and-exhaustiveness)'s exhaustiveness checks are built on patterns [Doc: JLS 25 §6.3.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-6.html#jls-6.3.1) [Doc: JLS 25 §14.30.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.30.2). The myth comes from the first example everyone sees, `if (o instanceof String s)`, where the cast is the only visible difference.
- *"The binding is in scope for the whole `if` statement."* It is in scope only where the match is certain: the `then` branch, not the `else` branch, and after the `if` only when the other branch cannot complete normally [Doc: JLS 25 §6.3.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-6.html#jls-6.3.2) [Lab: PatternScopeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s04/PatternScopeTest.java). The belief comes from ordinary block scoping, where a declaration is visible to the end of its block.
- *"A pattern variable is final."* Once true: in the Java 14 and 15 previews. Now: [Changed in Java 16: pattern variables are assignable unless declared `final`] [Doc: JEP 394](https://openjdk.org/jeps/394) [Lab: PatternScopeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s04/PatternScopeTest.java). Early articles written against the previews still say so.
- *"A pattern `instanceof` that is always true does not compile."* Once true: in Java 16 and 17. Now: it compiles [Changed in Java 21: the subtype restriction was dropped from JLS §15.20.2] [Doc: JLS 17 §15.20.2](https://docs.oracle.com/javase/specs/jls/se17/html/jls-15.html#jls-15.20.2) [Lab: PatternScopeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s04/PatternScopeTest.java). JEP 394 still lists the restriction as one of its refinements, which is where readers pick it up.
- *"A nested `String s` never matches `null`."* It does when `String` is the component's own type, because the pattern is then total; only a top-level pattern and a record pattern always reject `null` [Doc: JLS 25 §14.30.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.30.2) [Lab: RecordPatternTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s04/RecordPatternTest.java). The myth generalizes the top-level rule, which is the one every tutorial shows.
- *"A record pattern reads the fields directly, so an ignored component costs nothing."* It calls the accessor of every component, `_` included, left to right [Doc: JLS 25 §14.30.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.30.2) [Lab: RecordPatternTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s04/RecordPatternTest.java). The name "deconstruction pattern" suggests the reverse of the constructor, which assigns fields, so people assume matching reads them.
- *"`_` is just a convention for an unused name."* That was true in Java 1.0 to 8, where `_` was an identifier. Now: since Java 22 it declares an unnamed variable or pattern that cannot be read, and in Java 9 to 21 it was a compile error (unless the Java 21 preview was enabled) [Doc: JEP 456](https://openjdk.org/jeps/456) [Lab: UnnamedVariablesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s04/UnnamedVariablesTest.java). The convention comes from other languages (Scala, Python) and from Java code written before Java 9.

Questions that drill this section: [Q07.09](#q07-09), [Q07.10](#q07-10), and [Ex07.2](#ex07-2) for nested patterns over a sealed hierarchy.

## 5. Pattern matching for `switch`: guards, dominance, `null` and exhaustiveness
### The problem it solves

The order service from [§4](#4-pattern-matching-instanceof-record-patterns-and-unnamed-patterns) routes each event to a queue: large orders to manual review, ordinary ones to fulfilment, payments to the ledger, cancellations to refunds. On Java 17 the router was an `if/else` chain of `instanceof` tests (the `#### Legacy` code below). Two things about that chain were never checked by anything. First, completeness: when the team added a new event kind, the chain's final `else`, written for messages without a payload, swallowed it as well, and the new events were skipped for two weeks without a log line. Second, order: a branch for "any `Placed` event" placed above the branch for "a `Placed` event over the review threshold" made the review branch dead code, and the chain compiled without a warning. JEP 441 names the root cause: the intent is that each arm handles one case, "but there is nothing that enables the compiler to identify and enforce this invariant", because the code uses "an overly general control construct" [Doc: JEP 441](https://openjdk.org/jeps/441). A pattern `switch` is the specific construct: the compiler rejects a label that can never be chosen, and rejects a `switch` that does not cover every possible value, so both mistakes become compile errors instead of silent routing bugs.

### Mental model

Think of a mail-sorting line with numbered desks. Each desk has a rule on its sign (a type, a record shape, a constant) and may ask one extra question (the **guard**, written `when …`). An item walks the desks from the top and stops at the first desk whose rule fits and whose question gets a "yes". A "no" to the question sends the item on to the next desk, never back to the start. An item with nothing in it (`null`) is turned away at the door, unless there is a desk marked `case null`. The compiler inspects the line before it opens: a desk that no item could ever reach, because an earlier desk takes everything it would take, is an error (**dominance**), and so is a line with no desk for some kind of item (**exhaustiveness**).

```mermaid
sequenceDiagram
    participant C as "switch code"
    participant T as "typeSwitch call site"
    participant G as "guard"
    participant B as "case body"
    C->>C: selector null and no case null: Objects.requireNonNull throws NPE
    C->>T: (selector, restart = 0)
    T-->>C: index of the first label whose type fits, from the restart index
    C->>G: evaluate the guard of that label
    G-->>C: false
    C->>T: (selector, restart = index + 1)
    T-->>C: next index that fits (or the label count: default)
    C->>B: run the body of that label
```

What to notice: a failed guard makes the compiled code call the same call site again, starting after the label that failed. That is how "the first label that applies wins" is implemented, and it is why label order is semantics, not style: moving a label changes which body runs.

### How it actually works

**Selectors and labels.** Since Java 21 the selector of a `switch` may be of any reference type, or of `char`, `byte`, `short` or `int` [Doc: JEP 441](https://openjdk.org/jeps/441). `long`, `float`, `double` and `boolean` selectors need primitive patterns, which are a preview in Java 25: in the lab a `switch` on a `long` fails with `compiler.err.preview.feature.disabled.plural` [Preview in Java 25, JEP 507] [Doc: JEP 507](https://openjdk.org/jeps/507) [Lab: PatternSwitchRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s05/PatternSwitchRulesTest.java). A label is one of four forms: `case` with constants, `case null` (optionally `case null, default`), `case` with patterns and an optional guard, and `default` [Doc: JLS 25 §14.11.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.11.1). Every pattern must be applicable to the selector's type, with the same rule as `instanceof` in §4, and `case null` needs a reference selector: on an `int` the lab gets `compiler.err.prob.found.req` [Lab: PatternSwitchRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s05/PatternSwitchRulesTest.java). The arrow and colon forms, `yield` and the expression rules are [§2](#2-var-and-switch-expressions)'s; classic constant labels are [01 §3](01-java-oop-fundamentals.md#3-lexical-structure-operators-and-control-flow)'s.

**Which label applies.** JLS §14.11.1.2 fixes the order of the search [Doc: JLS 25 §14.11.1.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.11.1.2):
1. If the selector is `null`, only a `case null` label can apply.
2. Otherwise, the first label in source order that applies: a constant label when the constant equals the value, a pattern label when the value matches the pattern and the guard, if any, is `true`.
3. If none applies and there is a `default`, the `default` applies.

JEP 441 explains the choice: "Rather than attempt a complicated best-fit approach, we adopt a simpler semantics: The first case label appearing in a switch block that applies to a value is chosen" [Doc: JEP 441](https://openjdk.org/jeps/441). In the lab, with `case String` above `case CharSequence`, a `String` takes the first label and a `StringBuilder` the second [Lab: PatternSwitchRuntimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s05/PatternSwitchRuntimeTest.java).

**Guards.** A guard is `when` followed by a `boolean` (or `Boolean`) expression, allowed only on pattern labels. The pattern's bindings are in scope in the guard and in the body. Like a lambda body, a guard may read only locals that are final or effectively final, and a guard that is the constant `false` is an error [Doc: JLS 25 §14.11.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.11.1); the lab gets `compiler.err.cant.ref.non.effectively.final.var` and `compiler.err.guard.has.constant.expression.false` [Lab: PatternSwitchRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s05/PatternSwitchRulesTest.java). A guard runs only after its pattern has matched, so in the lab a guard on a `String` label runs once for each `String` selector and never for an `Integer` [Lab: PatternSwitchRuntimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s05/PatternSwitchRuntimeTest.java). Two kinds of failure end the search, with different exceptions. If a guard throws, "the switch completes abruptly for the same reason": the lab's guard that divides by zero throws `ArithmeticException` out of the `switch`. If matching a record pattern throws, because an accessor throws, the `switch` throws `MatchException` with the accessor's exception as its cause, as in §4 [Doc: JEP 441](https://openjdk.org/jeps/441) [Lab: PatternSwitchRuntimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s05/PatternSwitchRuntimeTest.java).

**Dominance: labels that can never be chosen.** "It is a compile-time error if any switch label in a switch block is dominated", meaning every value it applies to would already have been taken by an earlier label [Doc: JLS 25 §14.11.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.11.1). The rules, each with the key the lab records (`compiler.err.pattern.dominated` unless stated) [Lab: PatternSwitchRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s05/PatternSwitchRulesTest.java):
- An unguarded pattern label dominates a later pattern label whose pattern it dominates: `case CharSequence cs` before `case String s`, and `case String s` before `case String s when s.isEmpty()`.
- A guarded label dominates nothing, because the compiler does not analyze guards; JEP 441 calls that problem "undecidable in general". So `case Integer i when i <= 0` before `case Integer i` compiles, and that is the intended style. The one exception: a guard that is the constant `true` counts as unguarded, and two unconditional labels in a row give `compiler.err.duplicate.unconditional.pattern`.
- An unguarded type pattern dominates a later constant of its type: `case Integer i` before `case 42`. A guarded one does not: JLS 21 and 25 check only "an unguarded case pattern", and the lab compiles `case Integer i when i > 0` followed by `case 42`. JEP 441's prose says the opposite ("A guarded pattern case label dominates a constant case label if the same pattern case label without the guard does"); the specification, which `javac` follows, is the reference [Doc: JLS 21 §14.11.1](https://docs.oracle.com/javase/specs/jls/se21/html/jls-14.html#jls-14.11.1) [Doc: JLS 25 §14.11.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.11.1).
- A `default` may not precede a pattern label or `case null`, and `case null, default` must be the last label; both are reported as dominance. A `default` after an unconditional pattern (`case String t` on a `String` selector) gives `compiler.err.unconditional.pattern.and.default`.

The order this leaves is the one JEP 441 recommends: constants first, then guarded patterns, then unguarded patterns, then `default`. The lab compiles `case -1, 1`, then `case Integer j when j > 0`, then `case Integer j` [Lab: PatternSwitchRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s05/PatternSwitchRulesTest.java). JEP 441 compares dominance to `catch` clauses, where a clause for a subclass after a clause for its superclass is also an error [Doc: JEP 441](https://openjdk.org/jeps/441).

**Bindings, multiple patterns and fall-through.** A body must never run with a binding that was not initialized, so two rules follow [Doc: JLS 25 §14.11.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.11.1). A label with several patterns may not declare variables: `case Integer i, String s` fails (the lab's key is `compiler.err.flows.through.from.pattern`), while `case Integer _, String _` compiles since Java 22 (JEP 456, [§4](#4-pattern-matching-instanceof-record-patterns-and-unnamed-patterns)). And in the colon form, a statement group whose label declares a binding cannot be reached by falling through from the group above (`compiler.err.flows.through.to.pattern`), while falling through into a `default` that uses no binding compiles [Lab: PatternSwitchRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s05/PatternSwitchRulesTest.java).

**`null`.** JEP 441 kept the old behavior and made it visible: "without a `case null`, the switch throws `NullPointerException`, just as before", and "the `default` label does not match a null selector", for backward compatibility [Doc: JEP 441](https://openjdk.org/jeps/441). A `switch` that should handle `null` says so with `case null`, or with `case null, default` for "`null` or anything else" [Doc: JLS 25 §14.11.1.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.11.1.2). In the lab, a pattern `switch` with only a `default` throws for `null`, and `case null, default` returns the same result for `null` and for `42` [Lab: PatternSwitchRuntimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s05/PatternSwitchRuntimeTest.java). How the exception looks matters when diagnosing it: `javac` 25 compiles the check as a call to `Objects.requireNonNull` before the `switch` starts, so the `NullPointerException` has no message and its top frame is `java.util.Objects.requireNonNull`, with the `switch` line one frame below [Lab: PatternSwitchRuntimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s05/PatternSwitchRuntimeTest.java) [Lab: PatternSwitchCompiledFormTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s05/PatternSwitchCompiledFormTest.java). The message is empty because `requireNonNull` throws `new NullPointerException()` itself [Src: JDK 25, java.util.Objects](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/Objects.java), and JEP 358's detailed messages ([06 §1](06-java-exceptions-strings-io.md#1-the-exception-hierarchy-throwable-error-checked-and-unchecked)) cover only exceptions "created and thrown directly by the JVM" [Doc: JEP 358](https://openjdk.org/jeps/358).

**Exhaustiveness.** [§2](#2-var-and-switch-expressions) gave the rule: a `switch` expression, and an *enhanced* `switch` statement (one with a pattern, a `case null`, or a selector type outside the legacy ones), must be exhaustive. With patterns, "exhaustive" means that the unguarded labels **cover** the selector's type; guarded labels never count, because the compiler cannot know when their guards are true [Doc: JLS 25 §14.11.1.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.11.1.1). A set of labels covers a type when, among other rules:
- it contains a pattern that is unconditional for the type, or a `default`;
- the type is an enum and every constant is named;
- the type is a sealed interface or an `abstract` sealed class and every permitted subtype is covered, skipping a subtype that cannot be an instance of the selector's parameterization (JLS §14.11.1.1's `J<Integer>` example);
- the type is a record and a record pattern's component patterns each cover their component type; several record patterns can combine to cover it, as `Box(A a)`, `Box(B b)`, `Box(C c)` do for `Box(S s)` when `S` permits exactly `A`, `B` and `C`.

The lab checks each: a `switch` over `Object` with only `case String s` gives `compiler.err.not.exhaustive` as an expression and `compiler.err.not.exhaustive.statement` as a statement; a sealed switch that misses one permitted record gives `compiler.err.not.exhaustive`; the three `Box` patterns compile without a `default`; and `Pair(A a, A b)`, `Pair(B a, B b)`, `Pair(C a, C b)` do not compile, because no label matches a pair of an `A` and a `B` [Lab: PatternSwitchRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s05/PatternSwitchRulesTest.java). A `default` is still allowed in a `switch` that is already exhaustive; that permission is the trade-off of the next paragraphs.

**Qualified enum constants.** Java 21 also lets a `case` name an enum constant by its qualified name when the selector is not of the enum's type, for example a sealed interface that an enum implements. In the lab, a `switch` over `sealed interface Cur permits Coin, Note` with `case Coin.HEADS`, `case Coin.TAILS` and `case Note n` is exhaustive without `default`; the unqualified `case TAILS` there fails with `compiler.err.cant.resolve.location` [Doc: JEP 441](https://openjdk.org/jeps/441) [Lab: PatternSwitchRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s05/PatternSwitchRulesTest.java).

**The remainder: what exhaustiveness does not promise.** Exhaustiveness is checked against the classes the compiler sees. JEP 441 calls it "a compile-time approximation of true run-time exhaustiveness" and says that, "because of separate compilation", a new implementation may "show up at runtime, so the compiler will in this case insert a synthetic default clause that throws" [Doc: JEP 441](https://openjdk.org/jeps/441). When no label applies to a non-`null` value, a `switch` expression or an enhanced `switch` statement throws `MatchException` [Doc: JLS 25 §15.28.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-15.html#jls-15.28.2) [Doc: JLS 25 §14.11.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.11.3); the JVM itself "is not required to perform exhaustiveness checks" ([§3](#3-sealed-classes-and-interfaces)) [Doc: JLS 25 §13.4.2.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-13.html#jls-13.4.2.1). The lab compiles a `Client` against `sealed interface Shape permits Circle, Square`, recompiles only the library with a `Triangle` permitted, and loads both through a fresh class loader. The exhaustive `switch` still handles a `Circle` and throws `MatchException` for a `Triangle`; the same `switch` with a `default` returns `"unknown"` for it without any error; and recompiling `Client` against the new library fails with `compiler.err.not.exhaustive` [Lab: SealedSwitchEvolutionTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s05/SealedSwitchEvolutionTest.java). The enum version of the same failure is in [§2](#2-var-and-switch-expressions); [Q07.13](#q07-13) works the incident.

**How `javac` compiles a pattern `switch`.** A classic `switch` on a `String` uses no `invokedynamic` in the lab, and a classic enum `switch` uses the `$SwitchMap$` array of [§2](#2-var-and-switch-expressions); a pattern `switch` uses an `invokedynamic` call site. In the lab's `javac` 25 output [Lab: PatternSwitchCompiledFormTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s05/PatternSwitchCompiledFormTest.java):
1. Without `case null`, `Objects.requireNonNull(selector)` runs first; with `case null`, that call is absent.
2. One `invokedynamic`, bootstrapped by `java.lang.runtime.SwitchBootstraps.typeSwitch` (or `enumSwitch` when the selector is an enum and some label is a pattern), receives the selector and a restart index starting at 0. Its static arguments are the labels in source order, one per `case`: for `case String s when …`, `case String s`, `case Integer i when …`, `case Integer i`, `default`, they are `String`, `String`, `Integer`, `Integer`, and `default` has none.
3. The returned index feeds a `tableswitch` or `lookupswitch` whose targets are the bodies.
4. Each guard is compiled into its target: if the guard is `false`, the code stores the label's index plus one as the restart index and jumps back to the `invokedynamic`. A `switch` with two guards has exactly one call site and two backward jumps to it.

The call site's contract is in `SwitchBootstraps`' Javadoc: for a `null` target it returns -1; otherwise "the index of the first element in the labels array starting from the restart index" that matches (a `Class` assignable from the target's class, an equal `String` or `Integer`, or an `EnumDesc` naming the same constant); with no match, "the length of the labels array", which the compiled code sends to `default` or to the throwing synthetic default [Src: JDK 25, java.lang.runtime.SwitchBootstraps](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/runtime/SwitchBootstraps.java). The lab calls the bootstrap directly with the labels `String`, `CharSequence`, `Integer`: for `"s"` it returns 0 from restart 0, 1 from restart 1, and 3 (the label count) from restart 2; for a `StringBuilder` 1, for a `Double` 3, and for `null` -1 [Lab: PatternSwitchCompiledFormTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s05/PatternSwitchCompiledFormTest.java). In JDK 25, `typeSwitch` builds the test chain as bytecode with the Class-File API, defines it as a hidden nestmate class of the caller, and returns a `ConstantCallSite`, so this work happens once per call site, when it is first linked [Src: JDK 25, java.lang.runtime.SwitchBootstraps](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/runtime/SwitchBootstraps.java). That strategy belongs to the JDK, not to the JLS, and may change between releases; the bytecode `javac` emits only depends on the documented contract. `invokedynamic` and call sites in general are [05 §2](05-java-lambdas-streams-optional.md#2-how-lambdas-compile-and-capture-invokedynamic-and-effectively-final)'s topic.

**Data-oriented programming versus polymorphism.** A pattern `switch` over a sealed type puts one operation for every kind in one method; a polymorphic method puts every operation for one kind in one class. [§3](#3-sealed-classes-and-interfaces) explains the trade-off with the visitor pattern: the `switch` makes adding an operation cheap and adding a kind a compile error everywhere it matters, which is what you want when the set of kinds belongs to the domain. Use a polymorphic method when the behavior belongs to the data and outside code should be able to add kinds. For the enum case, [Q01.27](01-java-oop-fundamentals.md#q01-27) replaces a type-code `switch` with an enum; [Q07.08](#q07-08) works the design for a sealed hierarchy.

### Code

The approach: route every order event with one `switch` over the sealed `OrderEvent`, so the compiler checks that every kind has a label and that no label is dead; handle `null` explicitly; and order the labels the way dominance requires.

1. Put `case null` first, with the behavior the old chain had for a message without a payload.
2. For each type with a special case, write the guarded label before the unguarded one, so the guard is tried first and a `false` guard falls through to the general label.
3. Deconstruct `Cancelled` with a record pattern so the guard can test the `reason` component directly.
4. Name the two `Lifecycle` constants with qualified names, since the selector is the sealed interface, not the enum.
5. Write no `default`: the `switch` is exhaustive over the permitted types, so a new kind becomes a compile error in this method.

```java
// Excerpt of labs/java-language/src/main/java/dev/interview/javalanguage/m07/s05/EventRouter.java
    public static Route route(OrderEvent event) {
        return switch (event) {
            case null -> Route.SKIP;
            case Placed placed when placed.totalCents() >= REVIEW_THRESHOLD_CENTS -> Route.MANUAL_REVIEW;
            case Placed _ -> Route.FULFILMENT;
            case Paid _ -> Route.LEDGER;
            case Cancelled(var _, String reason) when reason == null || reason.isBlank() -> Route.MANUAL_REVIEW;
            case Cancelled _ -> Route.REFUNDS;
            case Lifecycle.ARCHIVED -> Route.SKIP;
            case Lifecycle.PURGED -> Route.AUDIT;
        };
    }
```

`OrderEvent` is `sealed interface OrderEvent permits Placed, Paid, Cancelled, Lifecycle`, with three one-line records (`Placed(String orderId, long totalCents)`, `Paid(String orderId, long amountCents)`, `Cancelled(String orderId, String reason)`) and `enum Lifecycle implements OrderEvent { ARCHIVED, PURGED }`. In the lab, the router sends an ordinary order to fulfilment and one at the threshold to review, a cancellation with a reason to refunds and one with a blank or `null` reason to review, `ARCHIVED` to skip, `PURGED` to audit, and `null` to skip [Lab: PatternSwitchRuntimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s05/PatternSwitchRuntimeTest.java). Swapping the two `Placed` labels is a compile error (`compiler.err.pattern.dominated`, the rule the lab tests with `String`), and the `case null` is what keeps the old chain's behavior for an empty message.

#### Legacy

On Java 17, the same routing is an `if/else` chain of `instanceof` patterns ([§4](#4-pattern-matching-instanceof-record-patterns-and-unnamed-patterns)), which still runs unchanged on Java 25:

```java
// Excerpt of labs/java-language/src/main/java/dev/interview/javalanguage/m07/s05/LegacyEventRouter.java
    public static Route route(OrderEvent event) {
        if (event instanceof Placed placed) {
            return placed.totalCents() >= EventRouter.REVIEW_THRESHOLD_CENTS ? Route.MANUAL_REVIEW : Route.FULFILMENT;
        } else if (event instanceof Paid) {
            return Route.LEDGER;
        } else if (event instanceof Cancelled cancelled) {
            String reason = cancelled.reason();
            return reason == null || reason.isBlank() ? Route.MANUAL_REVIEW : Route.REFUNDS;
        } else if (event == Lifecycle.ARCHIVED) {
            return Route.SKIP;
        } else if (event == Lifecycle.PURGED) {
            return Route.AUDIT;
        } else {
            // null (a message without payload) ends here, and so would a kind added later.
            return Route.SKIP;
        }
    }
```

The lab checks that both versions return the same route for nine inputs, `null` included [Lab: PatternSwitchRuntimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s05/PatternSwitchRuntimeTest.java). The difference is what the compiler knows: the final `else` takes `null` and any future kind alike, and nothing checks the order of the branches. On Java 8 and 11, each `instanceof` pattern becomes a test and a cast, and the enum constants stay `==` comparisons.

### Failure modes and operations

The `switch` is resolved when the class is compiled and its call site is linked once (see the compiled form above), so load, contention and timeouts play no part. The failures are about what the compiler could not see:
- **A kind added after compilation.** A library adds a permitted subtype (or an enum constant) and is deployed without recompiling its clients. An exhaustive `switch` without `default` throws `MatchException` for the new kind [Lab: SealedSwitchEvolutionTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s05/SealedSwitchEvolutionTest.java). Rebuilding the client against the new version names the gap at compile time, so the prevention is to rebuild and redeploy the clients of a sealed hierarchy whenever the hierarchy changes. [Q07.13](#q07-13) works the incident.
- **A `default` that hides the new kind.** The same `switch` with a `default` sends the new kind to the `default` branch without any error, at compile time or at run time [Lab: SealedSwitchEvolutionTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s05/SealedSwitchEvolutionTest.java). JEP 441 calls a match-all `default` in a `switch` that is already exhaustive "pernicious, since the compiler can do a better job of checking exhaustiveness without one" [Doc: JEP 441](https://openjdk.org/jeps/441). Keep a `default` only for open types (`Object`, a non-sealed interface), and make it log or throw, never silently return a value.
- **A `null` selector after a refactor.** The callout below.
- **Guards with side effects or cost.** A guard runs for every selector that matches its pattern, including those that then go to a later label, and an exception from it leaves the `switch` unwrapped [Lab: PatternSwitchRuntimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s05/PatternSwitchRuntimeTest.java). A guard that calls a remote service or a database runs once per matching event, in the order of the labels. Keep guards to pure, cheap tests on the bindings; do the expensive work in the body.
- **Accessors that throw.** A record pattern in a `case` calls accessors and turns their exceptions into `MatchException` ([§4](#4-pattern-matching-instanceof-record-patterns-and-unnamed-patterns)); the lab confirms it inside a `switch` [Lab: PatternSwitchRuntimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s05/PatternSwitchRuntimeTest.java). Read the "Caused by" line.

> [!IMPORTANT]
> **Production scenario: after a refactor to a pattern `switch`, some messages fail with a `NullPointerException` that has no message.** *As the interviewer frames it:* "We replaced the `if/else instanceof` chain in our event consumer with a pattern `switch`, as the code review asked. The tests passed. In production, about one message in a thousand now goes to the dead-letter queue (where the consumer parks messages it could not process, [31](31-kafka-reliability-and-spring-kafka.md)) with `java.lang.NullPointerException` and no message text. The stack trace starts in `java.util.Objects.requireNonNull` and then our router's `switch` line. The old code never failed on these messages."
> **Reasoning.** An NPE without a message at `Objects.requireNonNull` is not a dereference inside a branch, because a dereference would carry a detailed message [Doc: JEP 358](https://openjdk.org/jeps/358); it is the null check `javac` emits in front of a pattern `switch` that has no `case null` [Lab: PatternSwitchCompiledFormTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s05/PatternSwitchCompiledFormTest.java). So the selector itself was `null`, before any label was tried. The old chain handled that case without saying so: `null instanceof X` is `false` for every branch, so a `null` payload fell into the final `else`, which logged and skipped it, like `LegacyEventRouter` above. The new `switch` has no `case null`, and a `default` does not match `null` [Doc: JEP 441](https://openjdk.org/jeps/441) [Lab: PatternSwitchRuntimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s05/PatternSwitchRuntimeTest.java). The evidence to collect: the failing messages all lack a payload (for example a tombstone or a heartbeat on the topic), and no message with a payload fails. The fix is to restore the old behavior explicitly, with `case null -> …` (or `case null, default` when the old `else` also took unknown kinds), or to reject `null` at the consumer boundary with a clear error, if empty messages should not exist. Prevention: before such a refactor, write one test per branch of the old chain, including its implicit `null` path, and run them against both versions, as the lab's agreement test does; keep `null` as an explicit input in tests of any `switch` whose selector comes from outside.

> [!NOTE]
> **Version notes.** Java 17: pattern matching for `switch` as a preview, with guards written as `&&` inside the pattern [Doc: JEP 406](https://openjdk.org/jeps/406). Java 18: second preview; dominance forces a constant label before a guarded pattern of the same type, and exhaustiveness handles generic sealed types more precisely [Doc: JEP 420](https://openjdk.org/jeps/420). Java 19: third preview; `when` guards replace guarded patterns, and `null` handling is aligned with the legacy `switch` [Doc: JEP 427](https://openjdk.org/jeps/427). Java 20: fourth preview; an exhaustive `switch` over an enum throws `MatchException` instead of `IncompatibleClassChangeError`, and record patterns infer type arguments in `switch` [Doc: JEP 433](https://openjdk.org/jeps/433). Java 21: final, with parenthesized patterns removed and qualified enum constants added as case labels [Final since Java 21, JEP 441] [Doc: JEP 441](https://openjdk.org/jeps/441). In the lab, `javac` 25 rejects a pattern `switch` with `--release 20` (`compiler.err.feature.not.supported.in.source.plural`) and compiles it with `--release 21` [Lab: PatternSwitchRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s05/PatternSwitchRulesTest.java). Java 22: unnamed patterns, so several patterns in one label (`case Integer _, String _`) [Final since Java 22, JEP 456] [Doc: JEP 456](https://openjdk.org/jeps/456); the lab rejects that label with `--release 21` and compiles it with 22. Java 25: `switch` on `long`, `float`, `double` and `boolean`, and primitive type patterns in `case` labels [Preview in Java 25, JEP 507] [Doc: JEP 507](https://openjdk.org/jeps/507). On Java 8, 11 and 17 without preview features, the code in this section is written as the Legacy chain above.

### Best practices and anti-patterns

- Switch over a sealed type without a `default` when the `switch` should handle every kind, because then a new kind is a compile error in each `switch` that has to change, instead of a silent `default` branch [Doc: JEP 441](https://openjdk.org/jeps/441) [Lab: SealedSwitchEvolutionTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s05/SealedSwitchEvolutionTest.java).
- Order labels as constants, guarded patterns, unguarded patterns, then `default`, because that is the only order in which every label can be reached, and the compiler rejects most other orders as dominated [Doc: JLS 25 §14.11.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.11.1).
- Decide what `null` means for every `switch` whose selector comes from outside the method, and write `case null` or reject `null` at the boundary, because a pattern `switch` without `case null` throws a `NullPointerException` with no message [Lab: PatternSwitchRuntimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s05/PatternSwitchRuntimeTest.java).
- Keep guards pure and cheap, because a guard runs for every value that matches its pattern, and an exception from it leaves the `switch` unwrapped [Doc: JLS 25 §14.11.1.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.11.1.2).
- Put a condition in a guard rather than in an `if` inside the body, because the guard keeps the whole decision on the left of the arrow, where dominance and exhaustiveness checks can see the label structure [Doc: JEP 441](https://openjdk.org/jeps/441).
- Use qualified enum constants when an enum is one of the permitted subtypes, instead of `case Lifecycle l when l == Lifecycle.PURGED`, because the constants then count toward exhaustiveness [Doc: JEP 441](https://openjdk.org/jeps/441) [Lab: PatternSwitchRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s05/PatternSwitchRulesTest.java).
- Recompile every client of a sealed hierarchy when the hierarchy changes, because the JVM does not check old switches against new subtypes and the result is a `MatchException` at run time [Doc: JLS 25 §13.4.2.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-13.html#jls-13.4.2.1).
- Do not replace a polymorphic method with a `switch` on types the team does not own or that outside code extends, because no compiler check covers a non-sealed set of kinds, and the `switch` then needs a `default` that hides every new kind ([§3](#3-sealed-classes-and-interfaces)).

### Misconceptions and traps

- *"`switch` still cannot match `null`."* Once true: until Java 20, every `switch` threw `NullPointerException` for a `null` selector. Now: [Changed in Java 21: `case null` and `case null, default`] [Doc: JEP 441](https://openjdk.org/jeps/441) [Lab: PatternSwitchRuntimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s05/PatternSwitchRuntimeTest.java). The belief survives because a `switch` without `case null` still throws, `default` included, so old code behaves exactly as before.
- *"`default` catches `null` too."* It never does; only `case null` or `case null, default` does [Doc: JLS 25 §14.11.1.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.11.1.2). The word "default" suggests "everything else", and in an `if/else` chain the final `else` really does take `null`.
- *"The order of pattern labels does not matter, the compiler picks the most specific one."* The first label that applies wins, and a guard that fails moves on to the next label in source order [Doc: JEP 441](https://openjdk.org/jeps/441) [Lab: PatternSwitchRuntimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s05/PatternSwitchRuntimeTest.java). The myth comes from overload resolution, where the compiler does pick the most specific method, and from dominance errors, which make it look as if the compiler sorts labels; it only rejects orders it can prove wrong.
- *"An exhaustive `switch` can never fail at run time."* Exhaustiveness is checked against the classes seen at compile time; a subtype or constant added later reaches the synthetic default, which throws `MatchException` [Doc: JEP 441](https://openjdk.org/jeps/441) [Lab: SealedSwitchEvolutionTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s05/SealedSwitchEvolutionTest.java). A `null` selector without `case null` and an accessor or a guard that throws are the other run-time failures. The myth comes from languages with whole-program compilation, where the check is final.
- *"`default` is always the safe choice."* In an exhaustive `switch` over a sealed type or an enum, a `default` turns a compile error into silent misrouting when a new kind appears [Lab: SealedSwitchEvolutionTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s05/SealedSwitchEvolutionTest.java). The habit comes from classic `switch` statements, where a missing `default` could skip a value silently ([§2](#2-var-and-switch-expressions)).
- *"A guarded label also dominates a constant of its type."* JEP 441's prose says so, but JLS 21 and 25 check only unguarded labels, and `javac` 25 accepts `case Integer i when i > 0` followed by `case 42` [Doc: JLS 25 §14.11.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.11.1) [Lab: PatternSwitchRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s05/PatternSwitchRulesTest.java). The myth is the JEP's text read as the specification. In that lab `switch` the `case 42` label can in fact never run, because 42 matches the guarded label first [Doc: JLS 25 §14.11.1.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.11.1.2); the compiler does not analyze guards, so it cannot tell, which is one more reason to put constants first.

Questions that drill this section: [Q07.11](#q07-11), [Q07.12](#q07-12), [Q07.13](#q07-13), [Q07.08](#q07-08) for the design trade-off, and [Ex07.2](#ex07-2) for an exhaustive `switch` over a sealed hierarchy.

## 6. Java 25 language additions: module import declarations
### The problem it solves

A one-file utility that reads a directory, groups the files and prints a summary uses `Path` and `Files` (`java.nio.file`), `List`, `Map` and `TreeMap` (`java.util`), `Function` (`java.util.function`), `Collectors` (`java.util.stream`) and maybe `Duration` (`java.time`). Written with one import per type, the file opens with about eight import lines before any code, which is the case JEP 511 starts from: "the imports take almost as many lines as the code" [Doc: JEP 511](https://openjdk.org/jeps/511). The usual shortcut, one `import java.util.*;` per package, still needs a line per package and has its own trap: two on-demand imports that both offer a `List` (`java.util.*` and `java.awt.*`) make every use of `List` a compile error (`compiler.err.ref.ambiguous`) [Lab: ModuleImportRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s06/ModuleImportRulesTest.java). The error shows up in a file nobody edited when a JDK or library upgrade adds a type whose simple name the file already uses.

Java 25 adds one more import form, `import module java.base;`, which imports every exported package of a module in one line [Final since Java 25, JEP 511](https://openjdk.org/jeps/511). It shortens scripts, tests, teaching examples and compact source files. It does not make the ambiguity problem go away: one module import brings in far more names than any package import, so knowing how a clash is reported and resolved is part of using it.

### Mental model

**The module words this section needs** (the full treatment, with labs, is [§7](#7-the-module-system-jpms)). A module is a named set of packages described by a `module-info.java` file, and its directives decide who may use what:
- `requires M`: this module has a dependence on module `M`, so it reads `M` and may use what `M` exports [Doc: JLS 25 §7.7.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-7.html#jls-7.7.1).
- `requires transitive M`: as `requires`, and every module that reads this one also reads `M`, which is how a module whose API returns `M`'s types spares its users a `requires M` of their own [Doc: JLS 25 §7.7.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-7.html#jls-7.7.1).
- `exports p`: code in other modules may use the public and protected types of package `p` and their public and protected members, at compile time and at run time [Doc: JLS 25 §7.7.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-7.html#jls-7.7.2). A **qualified export**, `exports p to a, b`, grants that only to the modules `a` and `b`; "exported to this code" below means an unqualified export, or a qualified one that names the module the code is in.
- The **unnamed module**: code that belongs to no named module, which in practice is every class loaded from the class path, including a typical Spring Boot service. It reads every observable module [Doc: JLS 25 §7.7.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-7.html#jls-7.7.5), and since no qualified export can name it, it sees only unqualified exports.

Think of finding a colleague by first name. A **single-type import** (`import java.util.List;`) is a name tag you pinned on one person. A **type-import-on-demand** (`import java.util.*;`, also called a wildcard import) is one department's phone list. A **module import** (`import module java.base;`) is the whole company directory, including the partner companies the company has promised to bring along (the modules it `requires transitive`, [§7](#7-the-module-system-jpms)). When you call a name, the most specific source answers: a name tag beats a phone list, a phone list beats the company directory. When two entries on the same level answer to the same name, the call fails, and you settle it with a name tag. Nothing is looked up until you call a name, and nobody is hired because you opened the directory: imports are only a naming aid for the compiler.

| Import form | What it brings in | What wins on a clash |
|---|---|---|
| `import java.util.List;` (single-type) | one type | shadows the other three forms for that name |
| `import java.util.*;` (type-import-on-demand), and the implicit `import java.lang.*;` | every accessible type of one package, on demand | shadows module imports; two of them with the same name are ambiguous where it is used |
| `import static java.util.Map.*;` (static-import-on-demand) | the static members (and member types) of one type | shadows module imports |
| `import module java.base;` (single-module-import) | every public top-level type of every package the module exports to this code, plus the exports of the modules it `requires transitive` | shadows nothing; two of them (or one) with the same name are ambiguous where it is used |

The ranking comes from JLS 25 §6.4.1 [Doc: JLS 25 §6.4.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-6.html#jls-6.4.1), and the lab checks each row [Lab: ModuleImportRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s06/ModuleImportRulesTest.java).

### How it actually works

**What a module import imports.** The declaration is `import module ModuleName;`, a fifth kind of import declaration next to the four that existed before Java 25 [Doc: JLS 25 §7.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-7.html#jls-7.5). The JLS calls it a *single-module-import declaration*: it imports, on demand, "all the public top level classes and interfaces" of the packages the module exports to the current module, and of the packages exported by the modules the current module reads because it reads the named module, which in practice means the modules the named module `requires transitive` [Doc: JLS 25 §7.5.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-7.html#jls-7.5.5). Three consequences follow, each checked in the lab [Lab: ModuleImportRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s06/ModuleImportRulesTest.java):
- `import module java.base;` makes `List` and `Path` usable by their simple names, and the same class without the import fails with `compiler.err.cant.resolve.location`.
- Only top-level types come in. `Entry` is not imported by `import module java.base;` (`compiler.err.cant.resolve.location`), while `Map.Entry` works because `Map` is.
- Only `requires transitive` edges are followed. `java.sql` declares `requires transitive java.xml` (and `java.logging`, `java.transaction.xa`) and no transitive dependence on `java.base` [Src: JDK 25, java.sql module-info.java](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.sql/share/classes/module-info.java). So `import module java.sql;` alone brings in `java.sql.Date` and `javax.xml.transform.Source`, but not `List`.

"Exports to the current module" matters for qualified exports (`exports p to m`, [§7](#7-the-module-system-jpms)): a package exported only to named friends is imported only by code in those friends, and `import module M` gives code inside `M` no more than it gives code outside [Doc: JEP 511](https://openjdk.org/jeps/511). Code on the class path is in the **unnamed module** (the module that holds every class loaded from the class path, [§7](#7-the-module-system-jpms)), so it only ever sees unqualified exports. On the lab's JDK 25.0.5.1, `java.base` has 58 unqualified exports [Lab: ModuleImportSourcesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s06/ModuleImportSourcesTest.java), while the JEP's text says 54 [Doc: JEP 511](https://openjdk.org/jeps/511). The set of names a module import brings in is not fixed: it is whatever the module exports in the JDK or library version you compile against.

**Which modules you may import.** The named module must be read by the current module, or the import is a compile error [Doc: JLS 25 §7.5.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-7.html#jls-7.5.5). Module imports work in any compilation unit, inside a named module or not [Doc: JLS 25 §7.5.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-7.html#jls-7.5.5); the lab compiles its module-import sources as class-path code and the loaded classes report `getModule().isNamed()` as `false` [Lab: ModuleImportSourcesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s06/ModuleImportSourcesTest.java). From the class path, `import module java.desktop;` works, but `import module java.se;` fails with `compiler.err.import.module.does.not.read.unnamed`, and an unknown name fails with `compiler.err.import.module.not.found` [Lab: ModuleImportRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s06/ModuleImportRulesTest.java). The reason for `java.se` is that it is an aggregator module that exports no package of its own and is not among the root modules resolved for the unnamed module, so `import module java.se;` works only in an explicit module that `requires java.se` [Doc: JEP 511](https://openjdk.org/jeps/511). Since JDK 24 `java.se` declares `requires transitive java.base` [Doc: JEP 494](https://openjdk.org/jeps/494) [Src: JDK 25, java.se module-info.java](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.se/share/classes/module-info.java), so in such a module that one import covers the whole Java SE API. Importing the same module twice is allowed; the extra declarations are redundant [Doc: JLS 25 §7.5.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-7.html#jls-7.5.5) [Lab: ModuleImportRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s06/ModuleImportRulesTest.java).

**Ambiguity and shadowing.** Because a module import is an on-demand import, two imported types with the same simple name are not an error by themselves: the error, `compiler.err.ref.ambiguous`, is reported where the name is used [Doc: JEP 511](https://openjdk.org/jeps/511). In the lab, `import module java.base;` plus `import module java.desktop;` compiles while the class uses only `Path`, and fails as soon as it declares a `List`, with a message that names `java.awt.List` and `java.util.List` [Lab: ModuleImportRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s06/ModuleImportRulesTest.java). One module can clash with itself: `import module java.desktop;` alone makes `Element` ambiguous, and `javac` 25 names `org.w3c.dom.Element` (from `java.xml`, which `java.desktop` requires transitively) and `javax.swing.text.html.parser.Element` [Lab: ModuleImportRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s06/ModuleImportRulesTest.java) [Src: JDK 25, java.desktop module-info.java](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.desktop/share/classes/module-info.java). The clash is settled by a more specific import, following JLS 25 §6.4.1 [Doc: JLS 25 §6.4.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-6.html#jls-6.4.1):
- a single-type import shadows types of the same name from type-import-on-demand, static-import-on-demand and module imports (and top-level types in other files of the same package);
- a type-import-on-demand or a static-import-on-demand shadows types from module imports;
- a module import never shadows anything.

The implicit `import java.lang.*;` that every compilation unit carries [Doc: JLS 25 §7.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-7.html#jls-7.3) is a type-import-on-demand, so a `java.lang` type always wins over a module-imported type of the same name [Doc: JLS 25 §6.4.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-6.html#jls-6.4.1). A top-level type declared in the same package wins too: in the lab, a class named `List` in the same compilation unit takes precedence over `java.util.List` from `import module java.base;`. The lab also checks that the kind of declaration decides, not its position: `import java.util.*;` written before the two module imports still settles `List` as `java.util.List` [Lab: ModuleImportRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s06/ModuleImportRulesTest.java).

**Compile time only.** An import declaration only tells the compiler how to expand simple names; the class file records fully qualified names. In the lab, a class compiled with `import module java.base;` is byte-for-byte identical to the same class compiled with `import java.util.List; import java.nio.file.Path;` on the same line [Lab: ModuleImportSourcesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s06/ModuleImportSourcesTest.java). Nothing is loaded, linked or checked at run time because of a module import, and the program's module graph is the same as without it.

**Compact source files.** A *compact compilation unit* (a source file with methods and fields but no class declaration, such as `void main() { … }`, JLS 25 §7.3) implicitly imports `java.base`, "as if the declaration `import module java.base;` appeared at the beginning" [Doc: JLS 25 §7.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-7.html#jls-7.3) [Final since Java 25, JEP 512](https://openjdk.org/jeps/512). The console class `IO` is in `java.lang` [Src: JDK 25, java.lang.IO](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/IO.java), so it is available in every source file. In the lab, `void main() { List<String> names = List.of("a"); IO.println(names); }` compiles as a compact source file, and the same method inside `class Main { … }` fails on `List` [Lab: ModuleImportSourcesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s06/ModuleImportSourcesTest.java). How the launcher finds and runs such a `main` is in [Q01.02](01-java-oop-fundamentals.md#q01-02).

**The rest of Java 25's final language changes** are taught where they belong: flexible constructor bodies (statements before `super(…)`, JEP 513) in [01 §5](01-java-oop-fundamentals.md#5-constructors-and-initialization-order) and [Q01.13](01-java-oop-fundamentals.md#q01-13); compact source files and instance `main` methods (JEP 512) in [Q01.02](01-java-oop-fundamentals.md#q01-02). The map in [§1](#1-the-release-model-cadence-lts-and-preview-features) lists them by release.

### Code

**Approach.** Write the extension report from the problem statement with one module import instead of six single-type imports, and show how a real clash (`Date`) is settled. Steps:
1. Put `import module java.base;` at the top; every type the method uses (`Path`, `List`, `Map`, `TreeMap`, `Function`, `Collectors`) now resolves by its simple name.
2. In a second class that needs both `java.time.LocalDate` and `java.sql.Date`, import both modules and add `import java.sql.Date;`, because `Date` is exported by both `java.base` (`java.util.Date`) and `java.sql`.
3. Keep the two files outside the formatted source tree. The lab's formatter, palantir-java-format 2.102.0, stops with "Expected ; after import" on `import module` (observed in the lab build on 2026-11-29), so these files live in `src/test/resources/m07/s06/` and the tests compile and run them in memory with `javac` 25.

```java
package dev.interview.javalanguage.m07.s06;

import module java.base;

// One module import brings in Path (java.nio.file), List, Map and TreeMap (java.util),
// Function (java.util.function) and Collectors (java.util.stream).
public final class ExtensionReport {

    private ExtensionReport() {}

    public static Map<String, Long> countByExtension(List<Path> files) {
        return files.stream()
                .map(ExtensionReport::extension)
                .collect(Collectors.groupingBy(Function.identity(), TreeMap::new, Collectors.counting()));
    }

    private static String extension(Path file) {
        String name = file.getFileName().toString();
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1);
    }
}
```
<sub>Source: [labs/java-language/src/test/resources/m07/s06/ExtensionReport.java](../labs/java-language/src/test/resources/m07/s06/ExtensionReport.java)</sub>

In the lab, `countByExtension` over `notes.txt`, `docs/a.md`, `b.txt` and `Makefile` returns `{=1, md=1, txt=2}`, and the class is in the unnamed module [Lab: ModuleImportSourcesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s06/ModuleImportSourcesTest.java).

```java
package dev.interview.javalanguage.m07.s06;

import module java.base;
import module java.sql;
import java.sql.Date;

// java.base exports java.util.Date and java.sql exports java.sql.Date, so the simple name Date is ambiguous
// wherever it is used. The single-type import shadows both module imports and settles it.
public final class SqlDates {

    private SqlDates() {}

    public static Date toSqlDate(LocalDate day) {
        return Date.valueOf(day);
    }

    public static List<Date> toSqlDates(List<LocalDate> days) {
        return days.stream().map(SqlDates::toSqlDate).toList();
    }
}
```
<sub>Source: [labs/java-language/src/test/resources/m07/s06/SqlDates.java](../labs/java-language/src/test/resources/m07/s06/SqlDates.java)</sub>

In the lab, `toSqlDate` is declared to return `java.sql.Date` and turns 2025-09-16 into `2025-09-16`; without the last import line the same two module imports make `Date` a `compiler.err.ref.ambiguous` error [Lab: ModuleImportSourcesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s06/ModuleImportSourcesTest.java) [Lab: ModuleImportRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s06/ModuleImportRulesTest.java). The imports are grouped from least to most specific (module, on-demand, single-type), the order JEP 511 suggests because it mirrors shadowing [Doc: JEP 511](https://openjdk.org/jeps/511); the compiler itself ignores the order.

#### Legacy

Before Java 25, and in production code that prefers one visible origin per name, the same report lists each type:

```java
// Excerpt of labs/java-language/src/main/java/dev/interview/javalanguage/m07/s06/LegacyExtensionReport.java
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;
```

The method bodies are identical, and the lab checks that both reports return the same map [Lab: ModuleImportSourcesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s06/ModuleImportSourcesTest.java). Which import style a team picks changes nothing in the compiled code (see "Compile time only" above), only what a reader sees and what a later upgrade can break.

### Failure modes and operations

A module import has no run-time behavior, so load, memory and timeouts play no part. It fails at build time, in three ways:
- **A new ambiguity after an upgrade.** A module import brings in whatever the module exports in the version you compile against. If a JDK or library upgrade adds an exported type whose simple name your file uses from another import of the same or a lower rank, the file stops compiling with `compiler.err.ref.ambiguous`, although nobody edited it [Doc: JEP 511](https://openjdk.org/jeps/511) [Lab: ModuleImportRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s06/ModuleImportRulesTest.java). The fix is one single-type import; the prevention is to keep module imports out of code with a long life and many dependencies. JEP 511 names this risk itself: resolving such clashes "could be burdensome and lead to code that is brittle and difficult to read and maintain".
- **A build that targets an older release.** With `--release 24` or lower, `javac` 25 rejects `import module` with `compiler.err.feature.not.supported.in.source.plural` [Lab: ModuleImportRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s06/ModuleImportRulesTest.java). A library that must still run on Java 21 cannot use it.
- **Tooling that lags the language.** Formatters, linters and code generators parse Java with their own parsers. The lab's formatter rejects `import module` that `javac` 25 accepts, and the build fails in the formatting step (observed with palantir-java-format 2.102.0 on 2026-11-29; the same tool rejects the bare `_` pattern, [§4](#4-pattern-matching-instanceof-record-patterns-and-unnamed-patterns)). Upgrade the build plugins in the change that adopts the syntax, or keep the syntax out of the formatted tree.

> [!NOTE]
> **Version notes.** Java 23: module import declarations as a preview [Doc: JEP 476](https://openjdk.org/jeps/476). Java 24: second preview, which allowed a module to declare `requires transitive java.base` (so `java.se` now brings in `java.base`) and let type-import-on-demand declarations shadow module imports [Doc: JEP 494](https://openjdk.org/jeps/494). Java 25: final, unchanged from the second preview [Final since Java 25, JEP 511](https://openjdk.org/jeps/511); in the lab, `javac` 25 rejects them with `--release 23` and `--release 24` and accepts them with `--release 25` [Lab: ModuleImportRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s06/ModuleImportRulesTest.java). The implicit `java.base` import of compact source files arrived with the same series: unnamed classes and instance `main` methods previewed in Java 21 [Doc: JEP 445](https://openjdk.org/jeps/445), renamed implicitly declared classes in Java 22 and 23 [Doc: JEP 463](https://openjdk.org/jeps/463) [Doc: JEP 477](https://openjdk.org/jeps/477), simple source files in Java 24 [Doc: JEP 495](https://openjdk.org/jeps/495), and compact source files, final, in Java 25, where `IO` moved to `java.lang` and its methods are no longer imported implicitly [Final since Java 25, JEP 512](https://openjdk.org/jeps/512). On Java 8 to 21, write single-type or on-demand imports.

### Best practices and anti-patterns

- Use module imports in compact source files, scripts, JShell sessions, tests and prototypes, because there convenience matters more than knowing where each name comes from, which is the use JEP 511 was designed for [Doc: JEP 511](https://openjdk.org/jeps/511).
- Prefer single-type imports in long-lived production code, because each name's origin is then visible in review, and no type added by a later JDK or library version can make the file ambiguous [Doc: JLS 25 §6.4.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-6.html#jls-6.4.1).
- Settle a clash with a single-type import of the type you mean, not by moving import lines, because the kind of declaration decides which one wins and the order does not [Lab: ModuleImportRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s06/ModuleImportRulesTest.java).
- Import the module that owns the API you use (`java.sql`, `java.net.http`) rather than an aggregator, because a smaller set of names means fewer clashes, and `java.se` cannot be imported from class-path code at all [Lab: ModuleImportRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s06/ModuleImportRulesTest.java).
- Group imports as module imports, then on-demand imports, then single-type imports, because that order mirrors shadowing and tells the reader which line overrides which [Doc: JEP 511](https://openjdk.org/jeps/511).
- Upgrade formatters, linters and code generators before adopting `import module`, because a tool whose parser predates the syntax fails the build even though `javac` accepts the file (observed in the lab build, see Failure modes).

No **Security:** item: an import changes how the compiler spells names and leaves nothing in the class file, so it handles no input, secret or permission.

### Misconceptions and traps

- *"`import module` slows the program down or loads the whole module."* The class file is byte-for-byte the same as with single-type imports [Lab: ModuleImportSourcesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s06/ModuleImportSourcesTest.java), and the module graph does not change. The myth comes from languages where an import runs code or pulls in a file (a Python `import`, a C `#include`), and from the word "module", which sounds like a run-time unit.
- *"Module imports only work in code that is itself a module."* They work in any compilation unit, and class-path code in the unnamed module uses them [Doc: JLS 25 §7.5.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-7.html#jls-7.5.5) [Lab: ModuleImportSourcesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s06/ModuleImportSourcesTest.java). The belief comes from the module system's reputation as an all-or-nothing migration ([§7](#7-the-module-system-jpms)); the only class-path limit is that the module must be readable, which rules out `java.se`.
- *"`import module java.base;` is just a longer `import java.util.*;`."* It imports every package `java.base` exports (58 on JDK 25.0.5.1), and it ranks below an on-demand import: `import java.util.*;` overrides it [Lab: ModuleImportSourcesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s06/ModuleImportSourcesTest.java) [Lab: ModuleImportRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s06/ModuleImportRulesTest.java). Both are on-demand forms, which is where the confusion starts. In the Java 23 preview an on-demand import could not even override a module import [Changed in Java 24: on-demand imports shadow module imports] [Doc: JEP 494](https://openjdk.org/jeps/494).
- *"A module import brings in everything the module depends on."* Only the modules it `requires transitive`: `import module java.sql;` gives `javax.xml.transform.Source` but not `List` [Lab: ModuleImportRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s06/ModuleImportRulesTest.java). The myth mixes up `requires` (a dependence the module needs) with `requires transitive` (a dependence it passes on to its readers).
- *"Two modules exporting the same name is a compile error."* Only using the name is; the import lines themselves compile [Lab: ModuleImportRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s06/ModuleImportRulesTest.java). This is the same rule as for two wildcard imports, and the reason a clash can stay hidden until someone types the name, or until an upgrade adds it.

Questions that drill this section: [Q07.15](#q07-15) for module imports against wildcard imports, and [Q07.14](#q07-14) for where Java 25's additions sit in the LTS map.

## 7. The module system (JPMS)
### The problem it solves

Before Java 9, every JAR on the class path went into one flat namespace. Three failures came from that, and Java 8 had no defence against any of them:
- **Everything public was API.** A `public` class in a package called `internal` could be called by any other JAR, so library authors could not change their own internals without breaking someone. The JDK suffered from it most: code all over the ecosystem called `sun.misc.Unsafe` and other `sun.*` classes that were never meant to be used, which tied libraries to one JDK's implementation details [Doc: JEP 260](https://openjdk.org/jeps/260).
- **Missing or duplicated JARs showed up only at run time.** The class path has no notion of "this JAR needs that one". A missing dependency appears as a `NoClassDefFoundError` the first time some code path touches the class, maybe days after deployment. Two versions of the same library both load, and which class wins depends on class-path order, because the class loader searches its URLs in the order given (the "JAR hell" of large applications) [Doc: JEP 261](https://openjdk.org/jeps/261) [Src: JDK 25, URLClassLoader](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/net/URLClassLoader.java).
- **The runtime was all or nothing.** A service that used `java.base` and `java.sql` still shipped the whole JDK, because nothing said which parts of it the service needed [Doc: JEP 200](https://openjdk.org/jeps/200).

The **Java Platform Module System** (JPMS, [Final since Java 9, JEP 261](https://openjdk.org/jeps/261)) answers all three with one idea: a **module** is a named set of packages with a declaration, `module-info.java`, that says which other modules it needs and which of its packages other modules may use. The compiler and the JVM both enforce it. The JDK itself was split into modules (`java.base`, `java.sql`, `java.net.http`, …) [Doc: JEP 200](https://openjdk.org/jeps/200), and since Java 16 its internal packages are closed to application code by default (see the Version notes below). This is why a Java 8 service that reflects into JDK classes can fail at start-up on Java 17, the incident [Q07.25](#q07-25) works through.

### Mental model

Think of a module as an office building with a reception desk. The `module-info.java` is the building's rule sheet:
- `requires other.building` says "our staff may visit that building". Without it, the doors stay shut even if the other building has public rooms (**readability**).
- `exports some.floor` says "visitors may walk into the public rooms on this floor and talk to whoever sits at a public desk". Visitors still cannot open locked drawers (**accessibility**: public types and their public and protected members only).
- `opens some.floor` says "inspectors may open every drawer on this floor, at run time" (**deep reflection** with `setAccessible`). It does not let visitors in at compile time.
- `requires transitive` is a promise to your own visitors: "whoever may visit us may also visit that building", because our public rooms hand out its forms.
- Floors that are neither exported nor opened are staff-only, for everyone, including the inspectors (**strong encapsulation**).

Code on the class path lives in one shared, open-plan building with no rule sheet: the **unnamed module**. It can visit every building, but no named building lists it, so named modules cannot call into it.

```mermaid
flowchart LR
    R["root modules (--module, or the defaults for class-path code)"] --> RES["resolution: follow requires edges, check for missing modules and split packages"]
    RES --> G["readability graph: who reads whom (requires, requires transitive)"]
    G --> CT["compile time: javac allows a reference if the module reads the target and the package is exported"]
    G --> RT["run time: the JVM checks the same rule on every linked reference"]
    G --> REF["reflection: setAccessible needs the package opened to the caller"]
    EXP["exports p"] --> CT
    EXP --> RT
    OPN["opens p"] --> REF
```

What to notice: exports and opens are two separate permissions. Exports feeds the compile-time and run-time checks; opens feeds only reflection. Both checks happen on top of readability, which resolution decides once, before any code runs.

### How it actually works

**The declaration.** A module declaration names the module and lists directives: `requires` (with the modifiers `transitive` and `static`), `exports` and `opens` (each optionally qualified with `to` and a list of modules), `uses` and `provides … with` [Doc: JLS 25 §7.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-7.html#jls-7.7). A module that does not mention `java.base` has an implicitly declared dependence on it [Doc: JLS 25 §7.7.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-7.html#jls-7.7.1). Compiled, the declaration becomes `module-info.class` in the root of the module's JAR or directory, and the JVM reads it as a `ModuleDescriptor` [Doc: Java 25 API, ModuleFinder](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/module/ModuleFinder.html).

**Resolution builds the readability graph.** At start-up, the module system starts from the **root modules** (the module named by `--module`, or, for class-path code, every system module that exports at least one package without qualification, which is the rule since JDK 11), follows `requires` edges through the **observable** modules (those on the module path and in the runtime image), and fails fast if a required module is missing [Doc: JEP 261](https://openjdk.org/jeps/261). The result is a `Configuration`; defining it to class loaders gives a `ModuleLayer` (the boot layer for the application, or a child layer built at run time, which is how the lab loads its test modules) [Doc: Java 25 API, Configuration](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/module/Configuration.html). How a layer maps modules to class loaders is the subject of [08](08-jvm-memory-and-class-loading.md); here a layer is just "the set of modules the JVM is running with". Readability is fixed by this step: in the lab, a module that does not `requires m.lib` cannot use `m.lib`'s exported `Api` (`compiler.err.package.not.visible`) [Lab: ModuleAccessTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s07/ModuleAccessTest.java).

**`requires` modifiers.** `requires transitive M` gives every module that reads the current module an implied dependence on `M` too [Doc: JLS 25 §7.7.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-7.html#jls-7.7.1). Use it when `M`'s types appear in your exported API: in the lab, `m.app` requires only `m.mid`, `m.mid` declares `requires transitive m.lib`, and `m.app` compiles and runs against `m.lib.api.Api`; change it to a plain `requires` and `m.app` fails with `compiler.err.package.not.visible` [Lab: ModuleAccessTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s07/ModuleAccessTest.java). `requires static M` means "mandatory at compile time, optional at run time" [Doc: JLS 25 §7.7.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-7.html#jls-7.7.1): resolution does not pull `M` in. In the lab, a layer built with `m.app` as its only root leaves `m.lib` out even though it is on the module path, and the first call that touches `m.lib.api.Api` throws `NoClassDefFoundError`; with `m.lib` added as a root, the same call works [Lab: ModuleAccessTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s07/ModuleAccessTest.java). That is the pattern for optional integrations (an annotation processor's annotations, an optional metrics library): the code must check that the module is present before using it.

**Accessibility: exports.** For code outside a module, only the `public` and `protected` types of exported packages, and their `public` and `protected` members, are accessible, at compile time and at run time; nothing in a package that is not exported is [Doc: JLS 25 §7.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-7.html#jls-7.7). The JVM enforces this itself, not only `javac`. The lab shows each layer of enforcement [Lab: ModuleAccessTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s07/ModuleAccessTest.java):
- `javac` rejects a reference to `m.lib.internal.Secret` with `compiler.err.package.not.visible`, the same key as for a module that is not read;
- if `m.app` was compiled against a version of `m.lib` that exported the package and runs against one that does not (separate compilation, as after a library upgrade), the call fails at run time with `IllegalAccessError: … because module m.lib does not export m.lib.internal to module m.app`;
- reflection is checked too: `getMethod("s").invoke(…)` on that public method from class-path code throws `IllegalAccessException` ("module m.lib does not export m.lib.internal to unnamed module").

A **qualified export**, `exports p to friend.a, friend.b`, makes the package accessible to the listed modules only; in the lab, `m.friend` compiles against `m.lib.internal` and `m.app` does not [Lab: ModuleAccessTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s07/ModuleAccessTest.java). The JDK uses qualified exports to share internals between its own modules: `java.base` exports packages such as `jdk.internal.misc` only to a list of named JDK modules [Src: JDK 25, java.base module-info.java](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/module-info.java).

**Reflection: opens.** Frameworks that map objects (JSON mappers, ORMs, dependency-injection containers) read and write private fields with `setAccessible(true)`, which the JLS calls reflective access [Doc: JLS 25 §7.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-7.html#jls-7.7). `setAccessible` succeeds on a member of another module only if the member's package is **open** to the caller's module, or if the member is public in a public class of a package exported to the caller [Doc: Java 25 API, AccessibleObject.setAccessible](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/reflect/AccessibleObject.html#setAccessible(boolean)). Everything else throws `InaccessibleObjectException`, a `RuntimeException` added in Java 9 [Src: JDK 25, InaccessibleObjectException](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/reflect/InaccessibleObjectException.java). In the lab [Lab: ModuleReflectionTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s07/ModuleReflectionTest.java):
- with `exports m.lib.conf;`, calling the public `name()` reflectively works, and `setAccessible(true)` on the private field `secret` throws `InaccessibleObjectException: Unable to make field private java.lang.String m.lib.conf.Config.secret accessible: module m.lib does not "opens m.lib.conf" to unnamed module …`;
- with `opens m.lib.conf;` (and no `exports`), the same `setAccessible` works, but `javac` still rejects a compile-time reference to `m.lib.conf.Config` (`compiler.err.package.not.visible`): opens is a run-time-only permission;
- at run time an opened package also counts as exported, so `Module.isExported("m.lib.conf")` is `true` while the descriptor's `exports()` is empty [Doc: Java 25 API, Module.isExported](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Module.html#isExported(java.lang.String,java.lang.Module));
- `open module m.lib { }` opens every package to every module, so the deep reflection works without any `opens` line [Doc: JLS 25 §7.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-7.html#jls-7.7);
- `trySetAccessible()` returns `false` instead of throwing, which lets a library fall back quietly.

The JDK's own packages follow the same rule: from class-path code, `String.class.getDeclaredField("value").setAccessible(true)` throws `InaccessibleObjectException` ("module java.base does not "opens java.lang" to unnamed module") [Lab: ModuleReflectionTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s07/ModuleReflectionTest.java). The exceptions are the "critical internal APIs" such as `sun.misc.Unsafe`, which live in the module `jdk.unsupported`, which exports and opens `sun.misc` and `sun.reflect`, so they stay usable until they get supported replacements [Doc: JEP 260](https://openjdk.org/jeps/260).

**Breaking encapsulation on purpose: launcher options.** The `java` launcher can change a module's declaration at start-up [Doc: java man page, JDK 25](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html):
- `--add-opens module/package=target` opens a package to a module (`ALL-UNNAMED` means the class path). In the lab, the probe that fails without it prints `opened` when run with `--add-opens java.base/java.lang=ALL-UNNAMED` [Lab: LauncherFlagsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s07/LauncherFlagsTest.java);
- `--add-exports module/package=target` exports one, at compile time (`javac`) and at run time;
- `--add-reads`, `--add-modules` (add root modules, such as one only loaded reflectively), `--limit-modules` (shrink the observable modules) and `--patch-module` cover the rest. In the lab, a class-path program run with `--limit-modules java.base` has no `java.sql` in its boot layer, and `Class.forName("java.sql.Connection")` throws `ClassNotFoundException` [Lab: LauncherFlagsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s07/LauncherFlagsTest.java).

An executable JAR can carry the same grants in its manifest: the launcher reads `Add-Exports` and `Add-Opens` (values `module/package`, separated by spaces, granted to all unnamed modules) from the main manifest only when it starts the application with `java -jar` [Src: JDK 25, LauncherHelper.getMainClassFromJar](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/sun/launcher/LauncherHelper.java). A library JAR's manifest has no such effect.

**The unnamed module and automatic modules.** Every class loaded from the class path is in its class loader's unnamed module: in the lab, the test class reports `getModule().isNamed()` as `false` and `getName()` as `null`, while `String.class.getModule()` is `java.base` [Lab: ModuleGraphTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s07/ModuleGraphTest.java). The unnamed module reads every module and exports and opens all its packages, but a named module cannot declare a dependence on it (it has no name), and in the lab a named module's `canRead` of the unnamed module is `false` [Doc: JEP 261](https://openjdk.org/jeps/261) [Lab: ModuleGraphTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s07/ModuleGraphTest.java). To let modular code use a library that has no `module-info.class`, a plain JAR put on the **module path** becomes an **automatic module**. Its name comes from the `Automatic-Module-Name` manifest attribute if present, or else from the file name: the `.jar` suffix and the version part are dropped and non-alphanumeric characters become dots [Doc: Java 25 API, ModuleFinder.of](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/module/ModuleFinder.html#of(java.nio.file.Path...)). In the lab, `commons-text-1.13.0.jar` becomes `commons.text` with version `1.13.0`, the same file with `Automatic-Module-Name: org.apache.commons.text` becomes `org.apache.commons.text`, and the automatic module exports and opens every package and reads the unnamed module [Lab: ModuleGraphTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s07/ModuleGraphTest.java). A name derived from a file name changes when someone renames the file, which is why library maintainers publish `Automatic-Module-Name`.

**Split packages.** A package must belong to one module. The module system enforces this in two places, both checked in the lab [Lab: ModuleGraphTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s07/ModuleGraphTest.java):
- if a module reads two modules that both export `shared.util`, `javac` reports `compiler.err.package.clash.from.requires`, and resolution at run time fails with `ResolutionException: Modules m.a and m.b export package shared.util to module m.app` (the two names come in either order);
- even when neither exports it, two modules containing `shared.util` cannot be defined to one class loader: `defineModulesWithOneLoader` throws `LayerInstantiationException: Package shared.util in more than one module`. With one loader per module (`defineModulesWithManyLoaders`), the same two modules load. At start-up the JVM checks for split packages among the modules it maps to its built-in class loaders, which includes the application's modules from the module path, so there the split package stops the application before `main` [Src: JDK 25, ModuleBootstrap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/jdk/internal/module/ModuleBootstrap.java).

On the class path the same two JARs load without complaint and the first one on the path wins for each class [Src: JDK 25, URLClassLoader](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/net/URLClassLoader.java), which is how split packages hide in class-path applications until they move to the module path.

**Services.** `uses S` in a consumer and `provides S with Impl` in a provider replace the `META-INF/services` files of the class path (which still work for JARs on the class path) [Doc: Java 25 API, ServiceLoader](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/ServiceLoader.html). The provider's package does not have to be exported: `ServiceLoader` instantiates it anyway. Three details the lab checks [Lab: ModuleGraphTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s07/ModuleGraphTest.java):
- a module that calls `ServiceLoader.load` for a service it did not declare with `uses` gets `ServiceConfigurationError` ("… does not declare `uses`");
- provider modules nobody `requires` enter the graph only through **service binding**: `Configuration.resolveAndBind` adds them, plain `resolve` does not, so a layer resolved without binding finds no provider (the boot layer is resolved with binding [Src: JDK 25, jdk.internal.module.Modules](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/jdk/internal/module/Modules.java));
- `ServiceLoader.load(S.class)` searches from the thread's context class loader; in the lab that is the system class loader, which cannot see a child layer, so a host that loads plugins in its own layer must call `ServiceLoader.load(layer, S.class)`.

**`jlink`.** Because the JDK is modular, `jlink` can assemble a custom runtime image that holds only the modules an application needs and their dependences [Final since Java 9, JEP 282](https://openjdk.org/jeps/282). `jdeps --print-module-deps` prints the comma-separated module list to pass to `jlink --add-modules` [Doc: jdeps man page, JDK 25](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jdeps.html). Building small container images with it belongs to [49](49-containers-kubernetes-and-aws.md).

**In practice.** Most Spring Boot services never write a `module-info.java`: they run on the class path, so their code and their libraries are in unnamed modules, and the module system shows up for them only as the strong encapsulation of the JDK (the Framework vs language note below). Teams that do modularize get reliable configuration, enforced API boundaries and `jlink` images, and pay for it with `opens` lines for every framework that reflects on their classes and with libraries that are not modules yet. Boundaries between the packages of one application are usually enforced with architecture tests instead, which is how [52](52-ddd-and-clean-architecture.md) does it.

### Code

**Approach.** Build a small shop out of four modules and let a reflection-based "framework" read a private field, so each directive in one `module-info.java` has a visible job. Steps:
1. `shop.money` exports a `Money` record.
2. `shop.mapper` stands in for a JSON mapper: `FieldMapper.toMap` reads every declared field with `setAccessible(true)`.
3. `shop.billing` returns `Money` from its exported API, so it `requires transitive shop.money`; it uses the mapper, so it `requires shop.mapper`; it `exports` its API package, `opens` its model package to the mapper only, and keeps its tax table package hidden.
4. `shop.app` requires only `shop.billing` and still uses `Money`.

The sources live in `src/test/resources/m07/s07/shop/` and are compiled and loaded by the tests through `ModuleWorkspace`, because a `module-info.java` in the lab's own `src/main` would turn the whole lab into a module.

```java
module shop.billing {
    requires transitive shop.money; // Money appears in the exported API, so readers of shop.billing get it too
    requires shop.mapper; // used only inside this module

    exports shop.billing.api; // the public API: compile-time and run-time access to public types
    opens shop.billing.model to shop.mapper; // deep reflection, at run time only, for the mapper only
    // shop.billing.internal is neither exported nor opened: strongly encapsulated
}
```
<sub>Source: [labs/java-language/src/test/resources/m07/s07/shop/shop.billing/module-info.java](../labs/java-language/src/test/resources/m07/s07/shop/shop.billing/module-info.java)</sub>

```java
package shop.mapper;

import java.lang.reflect.Field;
import java.util.LinkedHashMap;
import java.util.Map;

public final class FieldMapper {

    private FieldMapper() {}

    // Deep reflection: setAccessible on private fields works only if the object's package is open to this module.
    public static Map<String, Object> toMap(Object object) throws IllegalAccessException {
        Map<String, Object> values = new LinkedHashMap<>();
        for (Field field : object.getClass().getDeclaredFields()) {
            field.setAccessible(true);
            values.put(field.getName(), field.get(object));
        }
        return values;
    }
}
```
<sub>Source: [labs/java-language/src/test/resources/m07/s07/shop/shop.mapper/shop/mapper/FieldMapper.java](../labs/java-language/src/test/resources/m07/s07/shop/shop.mapper/shop/mapper/FieldMapper.java)</sub>

```java
module shop.app {
    requires shop.billing; // no "requires shop.money": shop.billing passes it on with requires transitive

    exports shop.app;
}
```
<sub>Source: [labs/java-language/src/test/resources/m07/s07/shop/shop.app/module-info.java](../labs/java-language/src/test/resources/m07/s07/shop/shop.app/module-info.java)</sub>

In the lab, `shop.app.Main.run()` returns `Money[cents=11900, currency=EUR] {number=INV-7, total=Money[cents=11900, currency=EUR]}`, and the layer holds exactly the four modules. Each directive is then removed or bypassed once [Lab: ShopModulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s07/ShopModulesTest.java):
- without the `opens` line, the call fails inside `FieldMapper` with `InaccessibleObjectException` ("module shop.billing does not "opens shop.billing.model" to module shop.mapper"): the exact message a framework user sees;
- because the `opens` is qualified, test code on the class path still cannot `setAccessible` on `Invoice.number`;
- a class in `shop.app` that names `shop.billing.internal.TaxTable` fails with `compiler.err.package.not.visible`;
- with `requires shop.money;` instead of `requires transitive`, `shop.app` no longer compiles (`compiler.err.package.not.visible`).

Without modules (Java 8, or any class-path application today), the same four JARs need no declarations, and nothing stops `shop.app` from calling `TaxTable` or the mapper from reading any field.

### Failure modes and operations

The module system fails at three moments, and each has its own signal:
- **At start-up, during resolution.** A missing required module or a split package stops the JVM before `main` runs, with a `FindException` ("Module m.lib not found, required by m.app") or a `ResolutionException` naming the modules (or, for a split package inside one loader, `LayerInstantiationException`) [Lab: ModuleGraphTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s07/ModuleGraphTest.java). This is the point of reliable configuration: the failure is in the deploy, not hours later. It shows up when a service moves from the class path to the module path, or when a new dependency brings a second JAR that contains one of your packages.
- **On first use of a class.** A module that is observable but not in the graph (a `requires static` dependency nobody added, a module the application only loads by name, a `jlink` image built without a module used through reflection or `ServiceLoader`) produces `NoClassDefFoundError` or `ClassNotFoundException` on the code path that needs it [Lab: ModuleAccessTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s07/ModuleAccessTest.java) [Lab: LauncherFlagsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s07/LauncherFlagsTest.java). The fix is `--add-modules` (or `requires`), and for images, adding the module to `jlink --add-modules` and testing the image itself, not only the build. `jdeps` sees static references only, so modules used reflectively must be added by hand [Doc: jdeps man page, JDK 25](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jdeps.html).
- **On first reflective access.** `InaccessibleObjectException` from a framework at start-up or on the first request that serializes a type, typically right after a JDK upgrade or after a class moved into a module. The stack trace names the module, the package and the target module, which tells you exactly which `opens` (or `--add-opens`) is missing. The 11 → 17 version of this incident is [Q07.25](#q07-25).

Load plays no part: resolution runs once, at start-up, and the access checks are done when the JVM links a reference or when reflection is set up, not per call. To see what the JVM resolved, start it with `--show-module-resolution` (prints the resolution during start-up), use `--describe-module` for one module's declaration, and `java --list-modules` for what an image contains [Doc: java man page, JDK 25](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html). At deployment, every `--add-opens` and `--add-exports` lives in a launch script, a `JAVA_TOOL_OPTIONS` variable or an executable JAR's manifest, so keep them in one place under version control and review them on each JDK upgrade.

> [!NOTE]
> **Framework vs language.** The module system is the language and the JVM: `javac` checks readability and exports, the JVM checks them again when it links code and when reflection asks for access (JLS 25 §7.7, JEP 261). Spring adds no module rules of its own. A Spring Boot executable JAR is started by Boot's `JarLauncher`, which builds a `LaunchedClassLoader` (a `URLClassLoader` subclass) over `BOOT-INF/classes/` and the JARs in `BOOT-INF/lib/` and sets it as the thread's context class loader [Src: Spring Boot 4.1.2, Launcher](https://github.com/spring-projects/spring-boot/blob/v4.1.2/loader/spring-boot-loader/src/main/java/org/springframework/boot/loader/launch/Launcher.java) [Src: Spring Boot 4.1.2, JarUrlClassLoader](https://github.com/spring-projects/spring-boot/blob/v4.1.2/loader/spring-boot-loader/src/main/java/org/springframework/boot/loader/net/protocol/jar/JarUrlClassLoader.java). So the application and all its libraries are class-path code in an unnamed module, reflection by Spring, Hibernate or Jackson on your classes is never blocked by JPMS (all packages of an unnamed module are open to all modules [Src: JDK 25, AccessibleObject](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/reflect/AccessibleObject.java)), and only the JDK's own modules stay strongly encapsulated. How Boot packages and starts the application is in [20](20-spring-boot-autoconfiguration-and-config.md); compiler and launcher flags in the build are in [48](48-build-maven-and-gradle.md).

> [!NOTE]
> **Version notes.** Java 8: no modules; everything public on the class path is accessible, and `sun.*` internals are reachable with `setAccessible`. Java 9: the module system, the modular JDK and `jlink` [Final since Java 9, JEP 261](https://openjdk.org/jeps/261) [Doc: JEP 200](https://openjdk.org/jeps/200) [Doc: JEP 282](https://openjdk.org/jeps/282); internal JDK packages that existed in Java 8 stay open to class-path code by default, with a warning on first illegal access (`--illegal-access=permit`) [Doc: JEP 403](https://openjdk.org/jeps/403). Java 11: the default root modules for class-path code become every system module with an unqualified export (no longer `java.se`) [Doc: JEP 261](https://openjdk.org/jeps/261). Java 16: strong encapsulation by default (`--illegal-access=deny`) [Doc: JEP 396](https://openjdk.org/jeps/396). Java 17: `--illegal-access` is obsolete and has no effect except a warning; only `--add-opens`, `--add-exports` or the manifest attributes open JDK internals [Final since Java 17, JEP 403](https://openjdk.org/jeps/403); the JDK 25 `java` man page lists it under "Obsolete Java Options" [Doc: java man page, JDK 25](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html). Java 25 (default): same rules; module import declarations ([§6](#6-java-25-language-additions-module-import-declarations)) use module names but change nothing about access.

### Best practices and anti-patterns

- Export only the packages that form your API and keep implementation packages unexported, because whatever you export, someone will depend on, and the JVM then enforces the boundary for you [Doc: JLS 25 §7.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-7.html#jls-7.7).
- Use `requires transitive` exactly for the modules whose types appear in your exported signatures, because readers then compile without having to know your dependencies, and a plain `requires` for everything used only inside [Lab: ShopModulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s07/ShopModulesTest.java).
- Open packages to the framework module that needs them (`opens p to <its module name>`) rather than declaring an `open module`, because a qualified `opens` gives deep reflection to one module and keeps every other caller out [Lab: ShopModulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s07/ShopModulesTest.java).
- Publish `Automatic-Module-Name` in the manifest of every library that is not a module yet, because otherwise modular users depend on a name derived from your file name, which changes when the file is renamed [Doc: Java 25 API, ModuleFinder.of](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/module/ModuleFinder.html#of(java.nio.file.Path...)).
- Check that a `requires static` module is present (`ModuleLayer.findModule`) before using it, because otherwise the first call fails with `NoClassDefFoundError` [Lab: ModuleAccessTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s07/ModuleAccessTest.java).
- In a plugin host, pass the plugin layer to `ServiceLoader.load(layer, S.class)`, because the one-argument form searches from the context class loader and finds nothing in a child layer [Lab: ModuleGraphTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s07/ModuleGraphTest.java).
- Stay on the class path for a typical Spring Boot service unless you need `jlink` images or enforced boundaries between teams' code, because the frameworks expect it and an architecture test ([52](52-ddd-and-clean-architecture.md)) gives package boundaries at a fraction of the cost.
- **Security:** Treat every `--add-opens` and `Add-Opens` entry as a permanent hole: it opens that package to every class in the target module (all class-path code for `ALL-UNNAMED`) for the whole life of the JVM, not only to the library that needed it, because the JDK's strong encapsulation exists to protect the integrity of the platform [Doc: JEP 403](https://openjdk.org/jeps/403) [Doc: java man page, JDK 25](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html). Add each one with the library and version that needs it, and remove it when the library is upgraded.

### Misconceptions and traps

- *"Since Java 9, code has to be modular."* The class path still works in Java 25, and most applications use it [Lab: ModuleGraphTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s07/ModuleGraphTest.java). The myth comes from Java 9's launch, when the module system was the headline feature and the first JDK 9 builds broke tools that reached into JDK internals.
- *"`exports` makes private members reflectively accessible."* `exports` gives access to public and protected members only; `setAccessible` on a private field needs `opens` [Doc: JLS 25 §7.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-7.html#jls-7.7) [Lab: ModuleReflectionTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s07/ModuleReflectionTest.java). The confusion comes from the class-path years, when anything visible could be made accessible.
- *"`opens` is a stronger `exports`."* `opens` is run time only: an opened, unexported package cannot be compiled against [Lab: ModuleReflectionTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s07/ModuleReflectionTest.java). It feels stronger because at run time it grants more (all members), so people expect it to include compile-time access too.
- *"Access is only checked by `javac`."* The JVM checks it again: code compiled against an exported package fails with `IllegalAccessError` when it runs against a version that no longer exports it [Lab: ModuleAccessTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s07/ModuleAccessTest.java). The myth comes from `private`, which many developers know mainly as a compiler error.
- *"`--add-opens` is only a risk in production."* It removes the protection for that package for every caller in that runtime, in every environment where it is set [Doc: java man page, JDK 25](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html). It is often added to make a test or a local run pass and then copied into production launch scripts unchanged.
- *"`--illegal-access=permit` brings back the Java 8 behavior."* Once true: until Java 16 it opened the JDK's internal packages to class-path code. Now: since Java 17 the option is ignored with a warning [Changed in Java 17: --illegal-access is obsolete] [Doc: JEP 403](https://openjdk.org/jeps/403).

Questions that drill this section: [Q07.16](#q07-16) for the directives, [Q07.17](#q07-17) for `exports` against `opens`, [Q07.18](#q07-18) for class path against module path, and [Q07.25](#q07-25) for the upgrade incident. [Exercise 07.3](#ex07-3) builds a modular plugin host.

## 8. `HttpClient` and the library changes worth knowing
### The problem it solves

A Java 8 service checks the health of forty partner systems every minute with `HttpURLConnection`. One partner's load balancer starts accepting TCP connections and never sending a response. The poller does not fail: it stops. Each worker thread sits in `getResponseCode()`, and the thread pool fills one thread at a time until no partner is checked at all. Nobody set a timeout, and `HttpURLConnection` does not have one unless you set it: a connect or read timeout of zero "is interpreted as an infinite timeout", and zero is what a new connection starts with [Doc: Java 25 API, URLConnection](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/net/URLConnection.html). In the lab, a fresh connection reports 0 for both [Lab: HttpClientBasicsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s08/HttpClientBasicsTest.java).

Missing timeouts are only one of the old API's problems. The JEP that introduced its replacement lists the rest: `URLConnection` was designed for many protocols, "nearly all of which are now defunct (ftp, gopher, etc.)"; the API "predates HTTP/1.1 and is too abstract"; it is "hard to use, with many undocumented behaviors"; and "it works in blocking mode only (i.e., one thread per request/response)" [Doc: JEP 110](https://openjdk.org/jeps/110). There is also no HTTP/2. Each `HttpURLConnection` object is good for a single request [Doc: Java 25 API, HttpURLConnection](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/net/HttpURLConnection.html), so configuration such as timeouts has to be repeated on every request, and a forgotten setter is a silent default.

The second half of this section covers a different problem: the library grew a lot between Java 8 and 25, and interviewers expect you to know the additions and where they belong. Most of them already have a home in this guide; the map at the end of "How it actually works" points to each one and teaches only the few no other module owns.

### Mental model

Think of `HttpClient` as a **courier company**, not a courier. You set the company up once: which roads it prefers (HTTP/2 or HTTP/1.1), whether drivers follow a "moved to" sign (the redirect policy), how long a driver waits for a door to open (the connect timeout), and which drivers it employs (the executor). An `HttpRequest` is one **delivery order**, and it carries its own deadline: "if nobody answers within two seconds, come back" (the request timeout). `send` is the customer standing at the counter until the parcel comes back; `sendAsync` is the customer taking a ticket (a `CompletableFuture`) and leaving. The company keeps its vans (connections) and its dispatcher (a selector thread) between orders, which is why you run one company per town, not one per order.

`HttpURLConnection`, in the same picture, is hiring a new courier for each parcel and telling each one, every time, how long to wait. Forget to tell one, and they wait forever.

```mermaid
sequenceDiagram
    participant Caller as Caller thread
    participant Client as HttpClient
    participant Exec as Client executor
    participant Pool as Connection pool + selector thread
    participant Server as Partner server
    Caller->>Client: sendAsync(request, BodyHandlers.ofString())
    Client-->>Caller: CompletableFuture (returns at once)
    Note over Caller: caller is free to do other work
    Client->>Pool: reuse an open connection or open one (connectTimeout applies here only)
    Pool->>Server: GET /status
    Note over Client,Server: request timeout runs until the response arrives
    Server-->>Pool: 200 OK + body
    Pool->>Exec: deliver response, run dependent tasks
    Exec-->>Caller: future completes (thenApply stages run)
```

What to notice: the calling thread leaves at the second arrow and never blocks; the connect timeout covers only the step where a new connection is opened; and the wait for the answer is bounded only by the request's own `timeout`, which nothing inherits from the client.

### How it actually works

**The client, the request and the response.** `java.net.http.HttpClient` is the JDK's HTTP client [Final since Java 11, JEP 321](https://openjdk.org/jeps/321), in the module `java.net.http`. A builder configures "per-client state, like: the preferred protocol version ( HTTP/1.1 or HTTP/2 ), whether to follow redirects, a proxy, an authenticator, etc.", and "once built, an `HttpClient` is immutable, and can be used to send multiple requests" [Doc: Java 25 API, HttpClient](https://docs.oracle.com/en/java/javase/25/docs/api/java.net.http/java/net/http/HttpClient.html). An `HttpRequest` (URI, method, headers, body publisher, timeout) is built separately and is also immutable. Each call takes a `BodyHandler`, which decides what the body becomes: `BodyHandlers.ofString()`, `ofByteArray()`, `ofFile(path)`, `ofInputStream()`, `discarding()` [Doc: Java 25 API, HttpResponse](https://docs.oracle.com/en/java/javase/25/docs/api/java.net.http/java/net/http/HttpResponse.html). A 404 or 500 is a normal response, not an exception: in the lab, `/missing` returns a response with status 404 and its body [Lab: HttpClientBasicsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s08/HttpClientBasicsTest.java). In a class-path application nothing has to be declared to use it: in the lab's test JVM, `java.net.http` and `jdk.httpserver` are both in the boot layer, because class-path code gets every system module with an unqualified export as a root ([§7](#7-the-module-system-jpms)) [Lab: HttpClientBasicsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s08/HttpClientBasicsTest.java).

**`send` and `sendAsync`.** `send` "blocks until the request has been sent and the response has been received"; `sendAsync` "returns immediately with a `CompletableFuture<HttpResponse>`", which "completes when the response becomes available" [Doc: Java 25 API, HttpClient](https://docs.oracle.com/en/java/javase/25/docs/api/java.net.http/java/net/http/HttpClient.html). Failures follow the same split: `send` throws `IOException` (or a subclass), and the future of `sendAsync` "completes exceptionally with" it. In the lab, a request to a port with nobody listening throws `ConnectException` from `send`, and `sendAsync(...).join()` throws `CompletionException` whose cause is the `ConnectException` [Lab: HttpClientBasicsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s08/HttpClientBasicsTest.java). How futures compose (`thenApply`, `thenCompose`, `allOf`, `exceptionally`) is [13 §8](13-concurrency-executors-and-completablefuture.md#8-completablefuture-building-and-composing-asynchronous-results)'s topic; here it is enough that the client returns one. The asynchronous work runs on the client's **executor**: `Builder.executor` "sets the executor to be used for asynchronous and dependent tasks", and without it "a default executor is created for each newly built `HttpClient`", which "uses a thread pool, with a custom thread factory" [Doc: Java 25 API, HttpClient.Builder](https://docs.oracle.com/en/java/javase/25/docs/api/java.net.http/java/net/http/HttpClient.Builder.html). In JDK 25 that default is `Executors.newCachedThreadPool` over daemon threads named `HttpClient-<id>-Worker-<n>` [Src: JDK 25, HttpClientImpl](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.net.http/share/classes/jdk/internal/net/http/HttpClientImpl.java). In the lab, a counting executor passed to the builder received tasks during one `sendAsync`, and `client.executor()` is empty for a default client and present for this one [Lab: HttpClientBasicsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s08/HttpClientBasicsTest.java).

**HTTP/2 by default, with fallback.** A client built without `version(...)` will "prefer HTTP/2"; "each request will attempt to upgrade to HTTP/2. If the upgrade succeeds, then the response to this request will use HTTP/2 and all subsequent requests and responses to the same origin server will use HTTP/2. If the upgrade fails, then the response will be handled using HTTP/1.1" [Doc: Java 25 API, HttpClient.Builder](https://docs.oracle.com/en/java/javase/25/docs/api/java.net.http/java/net/http/HttpClient.Builder.html). In the lab, against the JDK's `HttpServer` (HTTP/1.1 only) over plain `http://`, a default client sends `Upgrade: h2c` and an `HTTP2-Settings` header, the server ignores them, and the response's `version()` is `HTTP_1_1`; with `version(HTTP_1_1)` on the builder no `Upgrade` header is sent [Lab: HttpClientBasicsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s08/HttpClientBasicsTest.java). The client also identifies itself with a `User-Agent` of `Java-http-client/` followed by the JDK version [Lab: HttpClientBasicsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s08/HttpClientBasicsTest.java).

**Two timeouts, two exceptions.** The **connect timeout** is client state: "if the connection cannot be established within the given duration", `send` throws `HttpConnectTimeoutException`; "if a new connection does not need to be established, for example if a connection can be reused from a previous request, then this timeout duration has no effect" [Doc: Java 25 API, HttpClient.Builder](https://docs.oracle.com/en/java/javase/25/docs/api/java.net.http/java/net/http/HttpClient.Builder.html). The **request timeout** is per request: "if the response is not received within the specified timeout then an `HttpTimeoutException` is thrown", and "the effect of not setting a timeout is the same as setting an infinite Duration, i.e. block forever" [Doc: Java 25 API, HttpRequest.Builder](https://docs.oracle.com/en/java/javase/25/docs/api/java.net.http/java/net/http/HttpRequest.Builder.html). There is no client-wide request timeout: in the lab, `HttpClient.Builder` has a `connectTimeout` method and no `timeout`, while `HttpRequest.Builder` has `timeout` [Lab: HttpClientBasicsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s08/HttpClientBasicsTest.java), so the request timeout must be set on every request. `HttpConnectTimeoutException` extends `HttpTimeoutException`, which extends `IOException` [Doc: Java 25 API, HttpConnectTimeoutException](https://docs.oracle.com/en/java/javase/25/docs/api/java.net.http/java/net/http/HttpConnectTimeoutException.html) [Doc: Java 25 API, HttpTimeoutException](https://docs.oracle.com/en/java/javase/25/docs/api/java.net.http/java/net/http/HttpTimeoutException.html), so a `catch (HttpTimeoutException e)` catches both, and the more specific one must come first if you want to tell them apart (the other order is a compile error, `compiler.err.except.already.caught`, checked in the same test class). In the lab, a handler that waits on a latch makes a 300 ms request timeout fail with exactly `HttpTimeoutException` ("request timed out"), from `send` and as the cause of the failed `sendAsync` future; and a client with a 200 ms connect timeout and no request timeout is still waiting after one second (`future.get(1, SECONDS)` times out and the future is not done), then completes normally once the test releases the latch [Lab: HttpClientTimeoutTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s08/HttpClientTimeoutTest.java). The test asserts only the outcome, never how long anything took (STYLE-GUIDE §7.5).

**Redirects are not followed by default.** The default policy is `NEVER`; `NORMAL` means "always redirect, except from HTTPS URLs to HTTP URLs", and `ALWAYS` follows every redirect [Doc: Java 25 API, HttpClient](https://docs.oracle.com/en/java/javase/25/docs/api/java.net.http/java/net/http/HttpClient.html). When redirection does not happen, "the response, containing the `3XX` response code, is returned, where it can be handled manually"; when it does, "the `301` and `302` status codes cause a `POST` request to be converted to a `GET` in the redirected request" [Src: JDK 25, HttpClient.Redirect](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.net.http/share/classes/java/net/http/HttpClient.java). This is the opposite of the old API, whose redirect following is "true by default" [Src: JDK 25, HttpURLConnection](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/net/HttpURLConnection.java). In the lab, the same `/moved` endpoint returns 302 with `Location: /status` to a default `HttpClient`, 200 to a client with `Redirect.NORMAL` (with the 302 kept in `previousResponse()`), and 200 to a plain `HttpURLConnection` [Lab: HttpClientBasicsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s08/HttpClientBasicsTest.java). Code migrated from `HttpURLConnection` that relied on redirects starts returning 3xx responses.

**One client, its pool and its threads.** "An `HttpClient` instance typically manages its own pools of connections, which it may then reuse as and when necessary. Connection pools are typically not shared between `HttpClient` instances. Creating a new client for each operation, though possible, will usually prevent reusing such connections" [Doc: Java 25 API, HttpClient](https://docs.oracle.com/en/java/javase/25/docs/api/java.net.http/java/net/http/HttpClient.html). In JDK 25 each client also starts its own `SelectorManager` thread, named `HttpClient-<id>-SelectorManager`, which drives the non-blocking I/O of all its connections [Src: JDK 25, HttpClientImpl](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.net.http/share/classes/jdk/internal/net/http/HttpClientImpl.java). In the lab, building one client adds exactly one thread with that name pattern, and `close()` ends it [Lab: HttpClientLifecycleTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s08/HttpClientLifecycleTest.java). Since Java 21 the client is `AutoCloseable`, with `shutdown()`, `shutdownNow()`, `awaitTermination(Duration)`, `isTerminated()` and `close()` (all `@since 21`); `close()` "initiates an orderly shutdown in which requests previously submitted ... are run to completion, but no new request will be accepted", and waits for that [Src: JDK 25, HttpClient](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.net.http/share/classes/java/net/http/HttpClient.java). If never closed, the client "releases its resources when an `HttpClient` instance is no longer strongly reachable, and all operations started on that instance have eventually completed", which "relies both on the garbage collector" and on every request finishing [Doc: Java 25 API, HttpClient](https://docs.oracle.com/en/java/javase/25/docs/api/java.net.http/java/net/http/HttpClient.html). In the lab, a closed client is terminated and rejects the next `send` with `IOException("closed")` [Lab: HttpClientLifecycleTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s08/HttpClientLifecycleTest.java). The same client also builds WebSocket connections (`newWebSocketBuilder()`) [Doc: Java 25 API, HttpClient](https://docs.oracle.com/en/java/javase/25/docs/api/java.net.http/java/net/http/HttpClient.html); WebSockets themselves are [36](36-realtime-websockets-sse.md)'s.

**The library map, Java 9 to 25.** Each row is the `@since` tag in the JDK 25 source and the module of this guide that teaches it; this section teaches only the rows marked "here" [Src: JDK 25, java.lang.Math](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Math.java) [Src: JDK 25, java.util.HexFormat](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/HexFormat.java) [Src: JDK 25, java.util.random.RandomGenerator](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/random/RandomGenerator.java) [Src: JDK 25, java.lang.ProcessHandle](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ProcessHandle.java) [Src: JDK 25, java.util.List](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/List.java) [Src: JDK 25, java.util.stream.Stream](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/stream/Stream.java) [Src: JDK 25, java.lang.String](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/String.java) [Src: JDK 25, java.nio.file.Files](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/nio/file/Files.java) [Src: JDK 25, java.util.SequencedCollection](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/SequencedCollection.java) [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java).

| First LTS | Addition (`@since`) | What it gives you | Taught in |
|---|---|---|---|
| 11 | `List.of`, `Set.of`, `Map.of` (9), `List.copyOf` (10) | unmodifiable collections that reject `null` | [04 §8](04-java-collections-internals.md#8-immutable-unmodifiable-and-fixed-size-lists) |
| 11 | `Optional.stream`, `or`, `ifPresentOrElse` (9), `orElseThrow()` (10), `isEmpty` (11) | fewer `isPresent`/`get` pairs | [05 §10](05-java-lambdas-streams-optional.md#10-optional-a-return-type-for-maybe-absent-results) |
| 11 | `Stream.takeWhile`, `dropWhile`, three-argument `iterate` (9) | short-circuiting on a condition | [05 §4](05-java-lambdas-streams-optional.md#4-stream-pipelines-laziness-short-circuiting-and-encounter-order) |
| 11 | `String.isBlank`, `strip`, `lines`, `repeat` (11) | Unicode-aware trimming and splitting | [06 §6](06-java-exceptions-strings-io.md#6-strings-the-pool-compact-strings-concatenation-and-the-string-api) |
| 11 | `Files.readString`, `writeString` (11) | a file as one `String`, UTF-8 by default | [06 §7](06-java-exceptions-strings-io.md#7-unicode-and-charsets-char-code-points-and-encodings) |
| 11 | `ProcessHandle` (9, JEP 102) | the JVM's own pid, process trees, `onExit` | here |
| 11 | `Math.multiplyHigh`, `fma` (9) | the high 64 bits of a product; fused multiply-add | here (table only) |
| 11 | `HttpClient` (11, JEP 321) | the client above | here |
| 17 | `String.indent` (12), `formatted` (15) | text-block helpers | [06 §6](06-java-exceptions-strings-io.md#6-strings-the-pool-compact-strings-concatenation-and-the-string-api) |
| 17 | `Math.absExact` (15) | `abs` that throws instead of returning `MIN_VALUE` | here |
| 17 | `Stream.toList()`, `mapMulti` (16) | an unmodifiable list; one-to-many without a stream per element | [04 §8](04-java-collections-internals.md#8-immutable-unmodifiable-and-fixed-size-lists), [05 §6](05-java-lambdas-streams-optional.md#6-primitive-streams-flatmap-mapmulti-and-reduce-vs-collect) |
| 17 | `HexFormat` (17) | hex encoding and decoding | here |
| 17 | `java.util.random.RandomGenerator` (17, JEP 356) | one interface for all generators, algorithms by name | here |
| 21 | `Math.ceilDiv`, `divideExact` (18) | rounding-up division; `MIN_VALUE / -1` that throws | here |
| 21 | `SequencedCollection` and friends (21) | `getFirst`, `getLast`, `reversed` on ordered collections | [04 §1](04-java-collections-internals.md#1-the-collections-framework-interfaces-contracts-and-sequenced-collections) |
| 21 | `Math.clamp` (21) | saturate a value into `[min, max]` | here |
| 21 | `HttpClient` `close()` and `shutdown` (21) | the client as a resource | here |
| 21 | `Thread.ofVirtual`, `Executors.newVirtualThreadPerTaskExecutor` (21) | virtual threads | [14](14-concurrency-virtual-threads.md) |
| 25 | `Stream.gather` (24, JEP 485) | custom intermediate operations | [05 §7](05-java-lambdas-streams-optional.md#7-stream-gatherers) |

The "here" rows, each run in the lab [Lab: LibraryAdditionsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s08/LibraryAdditionsTest.java):
- `Math.abs(Integer.MIN_VALUE)` returns `Integer.MIN_VALUE` (why is [Q01.04](01-java-oop-fundamentals.md#q01-04)); `Math.absExact(Integer.MIN_VALUE)` throws `ArithmeticException` with "Overflow to represent absolute value of Integer.MIN_VALUE". It joins `addExact`, `multiplyExact` and `toIntExact` from Java 8 ([01 §2](01-java-oop-fundamentals.md#2-primitive-types-conversions-and-overflow)); `divideExact` (18, below) adds the one overflowing division [Doc: Java 25 API, Math](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Math.html).
- `Math.clamp(150L, 0, 100)` is 100 and `clamp(-5L, 0, 100)` is 0; the `(long, int, int)` overload returns an `int`, so "the result always fits the int type", which makes it a safe saturating cast; `min > max` throws `IllegalArgumentException` [Doc: Java 25 API, Math](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Math.html).
- `HexFormat.of().formatHex(new byte[] {(byte) 0xCA, (byte) 0xFE, 1})` is `cafe01`, `HexFormat.ofDelimiter(":").withUpperCase()` gives `CA:FE:01`, `parseHex` reverses it and rejects an odd number of digits with `IllegalArgumentException` [Doc: Java 25 API, HexFormat](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/HexFormat.html). It replaces hand-written loops and the `javax.xml.bind.DatatypeConverter` calls that went away when Java 11 removed the `java.xml.bind` module [Doc: JEP 320](https://openjdk.org/jeps/320) ([§10](#10-migration-paths-from-java-8-to-25)).
- `RandomGenerator.of("L64X128MixRandom")` returns a generator by algorithm name, an unknown name throws `IllegalArgumentException`, and `RandomGenerator.getDefault()` is an `L32X64MixRandom` ("the default implementation selects L32X64MixRandom") [Src: JDK 25, java.util.random.RandomGenerator](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/random/RandomGenerator.java) [Doc: JEP 356](https://openjdk.org/jeps/356). Two generators made by `RandomGeneratorFactory.of("L64X128MixRandom").create(42L)` produce the same sequence, which is what a reproducible simulation or test needs. `Random`, `ThreadLocalRandom`, `SplittableRandom` and, through `Random`, `SecureRandom` implement the interface too [Doc: JEP 356](https://openjdk.org/jeps/356) (all four checked in the lab), so code typed against `RandomGenerator` can take any of them. The package documentation keeps one rule: an application that "requires a random number generator algorithm that is cryptographically secure ... should continue to use an instance of the class `java.security.SecureRandom`" [Doc: Java 25 API, java.util.random](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/random/package-summary.html).
- `ProcessHandle.current().pid()` is "the native process ID" of the JVM itself, with `info()` (command, arguments, start time) and `onExit()` for child processes [Doc: Java 25 API, ProcessHandle](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ProcessHandle.html); in the lab the pid is positive, the process is alive and `info().command()` is present. JEP 102 added it because "the limitations of the current API often force developers to resort to native code" [Doc: JEP 102](https://openjdk.org/jeps/102).
- `Math.divideExact(Integer.MIN_VALUE, -1)` throws `ArithmeticException` where `/` silently returns `MIN_VALUE`, and `Math.ceilDiv(7, 2)` is 4 (`ceilDiv(-7, 2)` is -3) [Doc: Java 25 API, Math](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Math.html). `multiplyHigh` and `fma` (9) appear in the table only: they matter in numeric code and rarely come up in interviews.

### Code

The approach: build one `HttpClient` for the application, give every request its own timeout, and turn every outcome into a value so that one silent partner cannot stop the others.
1. `newSharedClient` builds the client once, with a connect timeout and `Redirect.NORMAL` (redirects are opt-in).
2. `request` puts the per-request `timeout` on every `HttpRequest`, because the client's connect timeout does not bound the wait for an answer.
3. `fetch` uses `send` and maps an `IOException` (refused, timed out) to `Failed`.
4. `fetchAll` starts every call with `sendAsync`, recovers each future with `exceptionally`, and joins them with `allOf`, so the result keeps the input order and a failure becomes a `Failed` entry instead of failing the whole batch.

```java
package dev.interview.javalanguage.m07.s08;

import java.net.URI;

// The outcome of one status call: the partner answered (any status code), or the call failed.
public sealed interface StatusProbe {

    URI uri();

    record Answered(URI uri, int statusCode, String body) implements StatusProbe {}

    record Failed(URI uri, String reason) implements StatusProbe {}
}
```
<sub>Source: [labs/java-language/src/main/java/dev/interview/javalanguage/m07/s08/StatusProbe.java](../labs/java-language/src/main/java/dev/interview/javalanguage/m07/s08/StatusProbe.java)</sub>

```java
package dev.interview.javalanguage.m07.s08;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

// Polls partner status endpoints. The HttpClient is shared (one per application) and every request
// carries its own timeout, because the client's connectTimeout does not bound the wait for a response.
public final class PartnerStatusClient {

    private final HttpClient client;
    private final Duration requestTimeout;

    public PartnerStatusClient(HttpClient client, Duration requestTimeout) {
        this.client = Objects.requireNonNull(client);
        this.requestTimeout = Objects.requireNonNull(requestTimeout);
    }

    public static HttpClient newSharedClient(Duration connectTimeout) {
        return HttpClient.newBuilder()
                .connectTimeout(connectTimeout)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    public StatusProbe fetch(URI uri) throws InterruptedException {
        try {
            return answered(uri, client.send(request(uri), BodyHandlers.ofString()));
        } catch (IOException e) {
            return failed(uri, e);
        }
    }

    public CompletableFuture<List<StatusProbe>> fetchAll(List<URI> uris) {
        List<CompletableFuture<StatusProbe>> calls =
                uris.stream().map(this::fetchAsync).toList();
        return CompletableFuture.allOf(calls.toArray(new CompletableFuture<?>[0]))
                .thenApply(done -> calls.stream().map(CompletableFuture::join).toList());
    }

    private CompletableFuture<StatusProbe> fetchAsync(URI uri) {
        return client.sendAsync(request(uri), BodyHandlers.ofString())
                .thenApply(response -> answered(uri, response))
                .exceptionally(error -> failed(uri, error));
    }

    private HttpRequest request(URI uri) {
        return HttpRequest.newBuilder(uri).timeout(requestTimeout).GET().build();
    }

    private static StatusProbe answered(URI uri, HttpResponse<String> response) {
        return new StatusProbe.Answered(uri, response.statusCode(), response.body());
    }

    private static StatusProbe failed(URI uri, Throwable error) {
        Throwable cause =
                error instanceof CompletionException wrapped && wrapped.getCause() != null ? wrapped.getCause() : error;
        return new StatusProbe.Failed(uri, cause.getClass().getSimpleName());
    }
}
```
<sub>Source: [labs/java-language/src/main/java/dev/interview/javalanguage/m07/s08/PartnerStatusClient.java](../labs/java-language/src/main/java/dev/interview/javalanguage/m07/s08/PartnerStatusClient.java)</sub>

In the lab, against one loopback server, `fetchAll` of `/status`, `/slow` (never answers), `/missing` and a closed port returns, in that order, `Answered(…, 200, "OK")`, `Failed(…, "HttpTimeoutException")`, `Answered(…, 404, "no such partner")` and `Failed(…, "ConnectException")`, and `/moved` is answered with the 200 of its target [Lab: PartnerStatusClientTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s08/PartnerStatusClientTest.java). `StatusProbe` is a sealed interface of records ([§3](#3-sealed-classes-and-interfaces)), so a caller can `switch` over it without a `default`.

#### Legacy

The Java 8 version opens one `HttpURLConnection` per request and must set both timeouts on each one, because both default to 0, which waits forever. For a status of 400 or more, `getInputStream()` throws, so the body has to be read from the error stream instead [Doc: Java 25 API, HttpURLConnection](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/net/HttpURLConnection.html).

```java
package dev.interview.javalanguage.m07.s08;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;

// Java 8 style: one HttpURLConnection per request, blocking only. Both timeouts default to 0 (wait
// forever), so they must be set on every connection.
public final class LegacyStatusClient {

    private final int connectTimeoutMillis;
    private final int readTimeoutMillis;

    public LegacyStatusClient(int connectTimeoutMillis, int readTimeoutMillis) {
        this.connectTimeoutMillis = connectTimeoutMillis;
        this.readTimeoutMillis = readTimeoutMillis;
    }

    public StatusProbe fetch(URI uri) {
        try {
            HttpURLConnection connection = (HttpURLConnection) uri.toURL().openConnection();
            connection.setConnectTimeout(connectTimeoutMillis);
            connection.setReadTimeout(readTimeoutMillis);
            int status = connection.getResponseCode();
            return new StatusProbe.Answered(uri, status, body(connection, status));
        } catch (IOException e) {
            return new StatusProbe.Failed(uri, e.getClass().getSimpleName());
        }
    }

    // For a status of 400 or more, getInputStream() throws; the body is on the error stream instead.
    private static String body(HttpURLConnection connection, int status) throws IOException {
        InputStream stream = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
        if (stream == null) {
            return "";
        }
        try (stream) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
```
<sub>Source: [labs/java-language/src/main/java/dev/interview/javalanguage/m07/s08/LegacyStatusClient.java](../labs/java-language/src/main/java/dev/interview/javalanguage/m07/s08/LegacyStatusClient.java)</sub>

In the lab, it gives the same `StatusProbe` as `PartnerStatusClient` for `/status` and `/missing`, and its read timeout turns `/slow` into `Failed(…, "SocketTimeoutException")` [Lab: PartnerStatusClientTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s08/PartnerStatusClientTest.java). It has no asynchronous form: to check forty partners at once you need forty threads.

### Failure modes and operations

- **No request timeout.** The most common `HttpClient` failure, and the poller story above in a new form: without `HttpRequest.Builder.timeout`, a server that accepts the connection and never answers holds the call "forever" [Doc: Java 25 API, HttpRequest.Builder](https://docs.oracle.com/en/java/javase/25/docs/api/java.net.http/java/net/http/HttpRequest.Builder.html) [Lab: HttpClientTimeoutTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s08/HttpClientTimeoutTest.java). Under load, every thread that calls `send` blocks; with `sendAsync`, threads stay free but pending futures and open connections pile up instead. Nothing is logged, because nothing failed. The full incident, with its diagnosis, is [Q07.20](#q07-20). What bounds it: a request timeout on every call, and a cap on concurrent calls per partner (a `Semaphore` or a bulkhead, [42](42-resilience-patterns.md)).
- **A client per request.** It works, which is why it survives review: each new client gets its own connection pool and its own selector thread, so no connection is reused (a new connection, and for HTTPS a new TLS handshake, per call) and threads accumulate until the garbage collector notices the unreachable clients and their requests finish [Doc: Java 25 API, HttpClient](https://docs.oracle.com/en/java/javase/25/docs/api/java.net.http/java/net/http/HttpClient.html) [Lab: HttpClientLifecycleTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s08/HttpClientLifecycleTest.java). Under load it shows as a thread count that grows with traffic (count threads named `HttpClient-*-SelectorManager` in a thread dump) and as high connection churn. The fix is one shared client, or `try (var client = …)` where a short-lived client is really needed.
- **A `sendAsync` future nobody looks at.** If no stage handles the failure, the exception stays inside the future and nothing reports it: no uncaught-exception handler runs, because no thread died ([06 §5](06-java-exceptions-strings-io.md#5-exceptions-at-boundaries-and-uncaught-exceptions)). In the lab, the refused connection exists only as the future's cause until someone calls `join` [Lab: HttpClientBasicsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s08/HttpClientBasicsTest.java). Always end an async chain with `exceptionally`, `handle` or `whenComplete` that logs or maps the error ([13 §9](13-concurrency-executors-and-completablefuture.md#9-completablefuture-exceptions-threads-timeouts-and-cancellation)).
- **HTTP/2 negotiation surprises.** A default client tries HTTP/2 first: over `http://` it sends an `Upgrade: h2c` request header [Lab: HttpClientBasicsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s08/HttpClientBasicsTest.java), and an intermediary or server that mishandles the upgrade, or the headers, can break a request that works with `curl --http1.1`. `version(HttpClient.Version.HTTP_1_1)` on the builder removes the attempt; it is a per-client setting, so a partner that needs it gets its own client.
- **Migrated code that relied on redirects.** Moving from `HttpURLConnection` (follows redirects) to a default `HttpClient` (`NEVER`) turns 301 and 302 into responses the caller did not expect [Lab: HttpClientBasicsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s08/HttpClientBasicsTest.java).

Configuration: the connect timeout and redirect policy live on the builder (no defaults to rely on: no connect timeout, `NEVER`), the request timeout on each request (none by default) [Doc: Java 25 API, HttpClient.Builder](https://docs.oracle.com/en/java/javase/25/docs/api/java.net.http/java/net/http/HttpClient.Builder.html) [Doc: Java 25 API, HttpRequest.Builder](https://docs.oracle.com/en/java/javase/25/docs/api/java.net.http/java/net/http/HttpRequest.Builder.html). Observability: the `java.net.http` API has no metrics methods [Doc: Java 25 API, HttpClient](https://docs.oracle.com/en/java/javase/25/docs/api/java.net.http/java/net/http/HttpClient.html), so count requests in flight and completed per partner yourself, or through the framework's client instrumentation ([44](44-observability-logging-metrics-slos.md)): a missing timeout shows as in-flight calls rising while completed calls fall, and with `send`, a thread dump shows the workers waiting inside `HttpClient.send`. Deployment: proxies come from the default `ProxySelector` at build time, and "changing the system-wide values after an `HttpClient` instance has been built ... has no effect on already built instances" [Doc: Java 25 API, HttpClient](https://docs.oracle.com/en/java/javase/25/docs/api/java.net.http/java/net/http/HttpClient.html), so proxy settings must be in place before the shared client is built.

> [!NOTE]
> **Framework vs language.** `HttpClient` is the JDK's: its timeouts, redirect policy, executor and pool are what Java gives you. Spring's `RestClient` and its HTTP interface clients ([18](18-spring-mvc-and-rest-controllers.md), [33](33-rest-api-design.md)) are an API on top of a pluggable `ClientHttpRequestFactory`, and one of the factories is `JdkClientHttpRequestFactory`, "based on the Java `HttpClient`" [Src: spring-web 7.0.10, JdkClientHttpRequestFactory](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-web/src/main/java/org/springframework/http/client/JdkClientHttpRequestFactory.java). When no factory is given, `RestClient.builder()` picks Apache HttpClient 5, then Jetty, then Reactor Netty if one is on the class path, otherwise the JDK `HttpClient`, and only as a last resort the `HttpURLConnection`-based `SimpleClientHttpRequestFactory` [Src: spring-web 7.0.10, DefaultRestClientBuilder](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-web/src/main/java/org/springframework/web/client/DefaultRestClientBuilder.java). So a Spring service with none of those libraries already sends its `RestClient` calls through the JDK client, and inherits its defaults: the no-argument `JdkClientHttpRequestFactory` uses `HttpClient.newHttpClient()` and applies no timeout to the response until `setReadTimeout` is called [Src: spring-web 7.0.10, JdkClientHttpRequestFactory](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-web/src/main/java/org/springframework/http/client/JdkClientHttpRequestFactory.java). What Spring adds is message conversion, error status handling (`retrieve()` installs a default status handler that throws a `RestClientResponseException` for any error status, which `HttpClient` never does [Src: spring-web 7.0.10, StatusHandler](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-web/src/main/java/org/springframework/web/client/StatusHandler.java)) and interceptors; how Spring Boot configures the factory is [18](18-spring-mvc-and-rest-controllers.md)'s.

> [!NOTE]
> **Version notes.** Java 8: only `HttpURLConnection` (blocking, HTTP/1.1, timeouts 0 by default, redirects followed by default). Java 9 and 10: an HTTP/2 client in the incubator module `jdk.incubator.http` [Incubator in Java 9, JEP 110](https://openjdk.org/jeps/110). Java 11: standardized as `java.net.http.HttpClient`, and the incubated API removed [Final since Java 11, JEP 321](https://openjdk.org/jeps/321). Java 21: `HttpClient` implements `AutoCloseable`, with `shutdown`, `shutdownNow`, `awaitTermination`, `isTerminated` and `close` [Src: JDK 25, HttpClient](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.net.http/share/classes/java/net/http/HttpClient.java). Java 25 (default): same API. After 25: HTTP/3 support was delivered in JDK 26 [Doc: JEP 517](https://openjdk.org/jeps/517), a non-LTS release, so it is outside this guide's scope (SYLLABUS §9 decision 22). For the library map: `RandomGenerator` [Final since Java 17, JEP 356](https://openjdk.org/jeps/356), `ProcessHandle` [Final since Java 9, JEP 102](https://openjdk.org/jeps/102), and the other rows' `@since` values in the table above.

### Best practices and anti-patterns

- Build one `HttpClient` per application (or per partner with different settings) and share it, because the client owns the connection pool and the selector thread, and a client per request reuses neither [Doc: Java 25 API, HttpClient](https://docs.oracle.com/en/java/javase/25/docs/api/java.net.http/java/net/http/HttpClient.html).
- Set a `timeout` on every `HttpRequest`, because nothing else bounds the wait for a response: not the connect timeout, not the client [Lab: HttpClientTimeoutTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s08/HttpClientTimeoutTest.java). Build requests in one helper method, as `PartnerStatusClient.request` does, so no call site can forget it.
- Set a `connectTimeout` on the client too, because without one `connectTimeout()` is empty [Lab: HttpClientBasicsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s08/HttpClientBasicsTest.java) and Java sets no limit of its own on opening a connection to a host that drops connection attempts (a firewall, a dead node behind a stale DNS entry).
- Choose the redirect policy on purpose, and prefer `NORMAL` to `ALWAYS`, because `NORMAL` refuses to follow an HTTPS URL to an HTTP one [Doc: Java 25 API, HttpClient](https://docs.oracle.com/en/java/javase/25/docs/api/java.net.http/java/net/http/HttpClient.html).
- Check the status code of every response, because `HttpClient` returns 4xx and 5xx as normal responses and throws only for I/O failures [Lab: HttpClientBasicsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s08/HttpClientBasicsTest.java).
- End every `sendAsync` chain with a stage that handles the failure, because an unobserved exceptional future reports nothing.
- Cap concurrent `sendAsync` calls to one partner (a `Semaphore`, a bulkhead), because `sendAsync` makes it cheap to start thousands of calls and the partner, not your threads, becomes the limit ([42](42-resilience-patterns.md)).
- Use `Math.absExact`, `clamp` and the `*Exact` family where a wrapped value would be accepted downstream, and `HexFormat` instead of hand-written hex loops, because each replaces code that was easy to get subtly wrong [Lab: LibraryAdditionsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s08/LibraryAdditionsTest.java).
- **Security:** Keep certificate validation on: pass a configured `SSLContext` to `sslContext(...)` for a private CA instead of a trust-all `TrustManager`, because the default context is "normally adequate for client applications" [Src: JDK 25, HttpClient](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.net.http/share/classes/java/net/http/HttpClient.java), and a trust-all manager copied from a test into production accepts any server, including an attacker's. Validate URIs built from user input against an allow-list of hosts before sending, because a client that fetches any URL a caller supplies is a server-side request forgery hole, and `Redirect.ALWAYS` makes it worse by following wherever the target points. Never log request headers wholesale, because they carry `Authorization` tokens.
- **Security:** Use `SecureRandom`, not `RandomGenerator.of(...)` or `RandomGenerator.getDefault()`, for tokens, keys and anything an attacker must not predict, because the package documentation reserves cryptographic use for `SecureRandom` [Doc: Java 25 API, java.util.random](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/random/package-summary.html), and in the lab two seeded `L64X128MixRandom` generators produce the same sequence [Lab: LibraryAdditionsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s08/LibraryAdditionsTest.java).

### Misconceptions and traps

- *"`connectTimeout` bounds the whole request."* It bounds only the opening of a new connection, and has "no effect" when a pooled connection is reused [Doc: Java 25 API, HttpClient.Builder](https://docs.oracle.com/en/java/javase/25/docs/api/java.net.http/java/net/http/HttpClient.Builder.html); the wait for the response is bounded only by the request `timeout` [Lab: HttpClientTimeoutTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s08/HttpClientTimeoutTest.java). The myth comes from clients where one "timeout" setting covers everything, and from the word "timeout" in the builder.
- *"`HttpClient` follows redirects by default."* The default is `Redirect.NEVER` [Lab: HttpClientBasicsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s08/HttpClientBasicsTest.java). The belief comes from `HttpURLConnection`, browsers and `curl -L` habits; the old JDK client did follow them by default.
- *"`sendAsync` needs virtual threads to scale."* `sendAsync` does not block a thread per request: the client multiplexes its connections on one selector thread and runs dependent tasks on its executor [Src: JDK 25, HttpClientImpl](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.net.http/share/classes/jdk/internal/net/http/HttpClientImpl.java). Virtual threads ([14](14-concurrency-virtual-threads.md)) make the *blocking* `send` cheap; they are an alternative to `sendAsync`, not a requirement for it. The myth comes from Java 21's launch, when virtual threads were presented as the answer to every I/O scaling question.
- *"A `HttpTimeoutException` handler and an `HttpConnectTimeoutException` handler are separate cases."* `HttpConnectTimeoutException` is a subclass of `HttpTimeoutException`, so `catch (HttpTimeoutException e)` also catches connect timeouts, and a `catch` of the subclass placed after it does not compile: `javac` reports `compiler.err.except.already.caught` [Lab: HttpClientTimeoutTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s08/HttpClientTimeoutTest.java) (the catch-order rule is [06 §2](06-java-exceptions-strings-io.md#2-try-catch-and-finally-control-flow-and-compile-time-rules)'s). The two names suggest two siblings.
- *"`HttpClient` throws on a 404 or a 500."* Only I/O failures throw; every status code is a response [Lab: HttpClientBasicsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s08/HttpClientBasicsTest.java). The belief comes from Spring's `RestClient` and `RestTemplate`, which do turn error statuses into exceptions by default [Src: spring-web 7.0.10, StatusHandler](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-web/src/main/java/org/springframework/web/client/StatusHandler.java).
- *"Default HTTP/2 means every call uses HTTP/2."* It means each request *attempts* HTTP/2 and falls back to HTTP/1.1 if the upgrade fails [Doc: Java 25 API, HttpClient.Builder](https://docs.oracle.com/en/java/javase/25/docs/api/java.net.http/java/net/http/HttpClient.Builder.html); in the lab every response from the HTTP/1.1 server reports `HTTP_1_1` [Lab: HttpClientBasicsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s08/HttpClientBasicsTest.java). Check `response.version()` before attributing a performance result to HTTP/2. The myth comes from the builder's default, `HTTP_2`, being read as a setting of the connection rather than as a preference the server has to accept.

Questions that drill this section: [Q07.19](#q07-19) for the client's mechanics, [Q07.20](#q07-20) for the stuck-poller incident, and [Q07.21](#q07-21) for the library additions and the exact `Math` methods.

## 9. Date and time: from `Date` and `Calendar` to `java.time`
### The problem it solves

An invoicing service runs in a data centre in Bogotá, and every server's default zone is `America/Bogota`. The team moves it to containers, whose default zone is UTC. Nothing fails, and no test breaks. A week later, finance notices that invoices created in the evening are dated the next day. The code computes the issue date by formatting `new Date()` with a `SimpleDateFormat("yyyy-MM-dd")`, and that formatter silently takes the JVM's default zone when it is created. At 19:30 in Bogotá it is 00:30 UTC the next day, so on the new servers the same instant formats as `2026-12-01` instead of `2026-11-30`. In the lab, the same `Date` gives `2026-11-30` from a `LegacyInvoiceDates` created under `America/Bogota` and `2026-12-01` from one created under UTC [Lab: InvoiceDatesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s09/InvoiceDatesTest.java).

The same API has more traps of that kind. `Calendar` numbers months from 0, so `Calendar.JANUARY` is 0 and `DECEMBER` is 11 [Lab: LegacyDateTimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s09/LegacyDateTimeTest.java). `Date` and `Calendar` are mutable. `SimpleDateFormat` is lenient by default, so `2026-02-30` parses without complaint as March 2, and it is not thread-safe: "Date formats are not synchronized" [Doc: Java 25 API, SimpleDateFormat](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/text/SimpleDateFormat.html). The JEP that replaced it states the problem in one line: "the existing Java date and time classes are poor, mutable, and have unpredictable performance" [Doc: JEP 150](https://openjdk.org/jeps/150). Twice a year a daylight-saving change adds its own failure: a job scheduled at 02:30 local time runs twice in autumn or not at all in spring ([Q07.24](#q07-24)).

### Mental model

Each `java.time` type is **a label that says how much you know** about a moment. A birthday is a date and nothing else: `LocalDate`. "The shop opens at 09:00" is a time with no date and no place: `LocalTime`. "The meeting is on 1 July at 09:00" is a date and a time, but still no place, so it is not yet a moment anyone can agree on: `LocalDateTime`. Add the offset from UTC, "+02:00", and you have one exact moment: `OffsetDateTime`. Add instead the zone's name, "Europe/Berlin", and you have the moment plus the rules that say what the offset will be on any other date, including the daylight-saving changes: `ZonedDateTime`. Strip everything human from the moment and keep only "seconds and nanoseconds since 1970-01-01T00:00Z": `Instant`. Two kinds of amount sit beside them: `Duration` counts machine time (seconds), `Period` counts calendar time (years, months, days).

The old API had one label for everything. A `java.util.Date` is "a specific instant in time, with millisecond precision" [Doc: Java 25 API, Date](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/Date.html), so it cannot say "a birthday", and a `Calendar` is a mutable instant plus a zone plus a set of fields. Code had to remember which part of a `Date` mattered.

```mermaid
flowchart LR
    LD["LocalDate (date)"] --> LDT["LocalDateTime (date + time)"]
    LT["LocalTime (time)"] --> LDT
    LDT -- "+ ZoneOffset" --> ODT["OffsetDateTime (an instant + its offset)"]
    LDT -- "+ ZoneId (rules)" --> ZDT["ZonedDateTime (an instant + zone rules)"]
    ODT -- "toInstant()" --> I["Instant (point on the UTC timeline)"]
    ZDT -- "toInstant()" --> I
    D["java.util.Date"] -.->|"Date.from / toInstant"| I
    GC["GregorianCalendar"] -.->|"GregorianCalendar.from / toZonedDateTime"| ZDT
```

What to notice: only the types to the right of the zone or offset arrows are moments on the timeline; choosing a type is choosing what information you store, and moving left (dropping the zone) loses information that cannot be recovered.

### How it actually works

**The legacy types and what replaces each.** The old classes were added in layers: `Date` in 1.0, `Calendar`, `GregorianCalendar`, `TimeZone`, `SimpleTimeZone` and `SimpleDateFormat` in 1.1 [Src: JDK 25, java.util.Date](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/Date.java) [Src: JDK 25, java.util.Calendar](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/Calendar.java). Since 1.1, `Date`'s own field methods (`getYear`, `getMonth`, the `Date(int year, int month, int date)` constructor) are deprecated in favour of `Calendar` [Doc: Java 25 API, Date](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/Date.html), which left `Date` as a mutable wrapper around a `long` of milliseconds.

| Legacy type | What it really is | Failure mode | `java.time` replacement |
|---|---|---|---|
| `java.util.Date` | an instant in milliseconds, mutable (`setTime`) | `toString` prints it in the JVM's default zone, which suggests it stores one; a mutated `Date` breaks the `HashMap` it is a key of | `Instant` |
| `Calendar`, `GregorianCalendar` | a mutable instant + a `TimeZone` + computed fields | months from 0; lenient by default, so field overflow rolls over instead of failing | `ZonedDateTime` (`LocalDate` and friends when the zone is not part of the value) |
| `TimeZone` | a zone ID with its rules | `getTimeZone` returns GMT for an ID it does not know | `ZoneId` (and `ZoneOffset` for a fixed offset) |
| `SimpleTimeZone` | a raw offset plus one DST rule | "cannot handle historical changes in the offset" | `ZoneId` with the tz database's rules |
| `SimpleDateFormat` | a mutable formatter holding a `Calendar` | not thread-safe; lenient by default; takes the default zone when created | `DateTimeFormatter` |

Each row is run in the lab or quoted from the class documentation. A `Calendar` set to `2026, 11, 30` is December 30 because month 11 is December, and `add(DAY_OF_MONTH, 2)` changes that same object to January 1, 2027 [Lab: LegacyDateTimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s09/LegacyDateTimeTest.java). A lenient `Calendar` set to February 30, 2026 reads back as March 2; with `setLenient(false)`, `getTime()` throws `IllegalArgumentException` [Doc: Java 25 API, Calendar](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/Calendar.html) [Lab: LegacyDateTimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s09/LegacyDateTimeTest.java). `new Date(0).toString()` is `Thu Jan 01 00:00:00 UTC 1970` under a UTC default and `Wed Dec 31 19:00:00 … 1969` under `America/Bogota`, while `getTime()` stays 0: the zone in the text belongs to the JVM, not to the `Date` [Lab: LegacyDateTimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s09/LegacyDateTimeTest.java). `TimeZone.getTimeZone` returns "the GMT zone if the given ID cannot be understood" [Doc: Java 25 API, TimeZone](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/TimeZone.html), so a typo such as `Europe/Berln` silently becomes GMT, where `ZoneId.of("Europe/Berln")` throws `ZoneRulesException: Unknown time-zone ID` [Lab: LegacyDateTimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s09/LegacyDateTimeTest.java). `SimpleTimeZone` "holds an offset from GMT ... and start and end rules for a daylight saving time schedule. Since it only holds single values for each, it cannot handle historical changes in the offset from GMT and the daylight saving schedule" [Doc: Java 25 API, SimpleTimeZone](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/SimpleTimeZone.html). The `SimpleDateFormat` contract continues after "not synchronized": "It is recommended to create separate format instances for each thread. If multiple threads access a format concurrently, it must be synchronized externally", and its API note points to `DateTimeFormatter` "as an immutable and thread-safe alternative" [Doc: Java 25 API, SimpleDateFormat](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/text/SimpleDateFormat.html). The guide states the race from the documentation only: a test cannot make it happen reliably (STYLE-GUIDE §7.5).

**`java.time`: immutable values.** JSR 310 became `java.time` in Java 8 [Final since Java 8, JEP 150](https://openjdk.org/jeps/150), with "immutable implementations" as a goal and Joda-Time as its starting point: "there has been a long-standing desire for a better date and time API based on the Joda-Time project" [Doc: JEP 150](https://openjdk.org/jeps/150). In the package, "all the classes are immutable and thread-safe" [Doc: Java 25 API, java.time](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/package-summary.html). Every "change" returns a new object: `LocalDate.of(2026, 1, 31).plusDays(1)` is a new `2026-02-01` and the original is still January 31 [Lab: JavaTimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s09/JavaTimeTest.java). Months run from 1 to 12 (and the `Month` enum). `LocalDateTime` "cannot represent an instant on the time-line without additional information such as an offset or time-zone" [Doc: Java 25 API, LocalDateTime](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/LocalDateTime.html). `OffsetDateTime` adds the offset; the class documentation advises `ZonedDateTime` or `Instant` for modelling data "in simpler applications", and `OffsetDateTime` "when communicating to a database or in a network protocol" [Doc: Java 25 API, OffsetDateTime](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/OffsetDateTime.html).

**Month-end arithmetic clamps.** `plusMonths` keeps the day of month when it can and otherwise uses the last valid day: in the lab, January 31, 2026 plus one month is February 28, February 29, 2024 plus one month is March 29, and February 29, 2024 plus one year is February 28, 2025 [Lab: JavaTimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s09/JavaTimeTest.java) [Doc: Java 25 API, LocalDate](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/LocalDate.html). So `start.plusMonths(1).plusMonths(1)` is not always `start.plusMonths(2)`: a monthly billing date must be computed from the original start date each time, which is the first criterion of [Ex07.1](#ex07-1).

**Zones, offsets and the two DST cases.** A `ZoneId` such as `Europe/Berlin` names a set of rules; a `ZoneOffset` such as `+02:00` is one fixed offset and is itself a `ZoneId`: `ZoneId.of("+02:00")` returns a `ZoneOffset` whose rules are fixed, while Berlin's are not [Doc: Java 25 API, ZoneId](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/ZoneId.html) [Lab: JavaTimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s09/JavaTimeTest.java). Converting a local date-time to an instant has three cases: normal (one valid offset), a **gap** "with zero valid offsets", when clocks jump forward, and an **overlap** "with two valid offsets", when clocks are set back. For a gap, "the resulting zoned date-time will have a local date-time shifted forwards by the length of the Gap"; for an overlap, "the previous offset will be retained. If there is no previous offset, or the previous offset is invalid, then the earlier offset is used", and `withEarlierOffsetAtOverlap()` and `withLaterOffsetAtOverlap()` choose explicitly [Doc: Java 25 API, ZonedDateTime](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/ZonedDateTime.html). In the lab, the JDK's rules put Berlin's 2026 changes at 02:00 on March 29 (a one-hour gap) and 03:00 on October 25 (an overlap); `ZonedDateTime.of(2026-03-29T02:30, Europe/Berlin)` becomes 03:30+02:00, `ZonedDateTime.ofStrict` with +01:00 rejects that local time with a `DateTimeException` ("does not exist in zone 'Europe/Berlin' due to a gap"), and 2026-10-25T02:30 resolves to +02:00, the earlier offset, with `withLaterOffsetAtOverlap()` giving +01:00, one hour later on the timeline [Lab: JavaTimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s09/JavaTimeTest.java).

**`Duration` and `Period`.** `Duration` is time-based and `Period` date-based, and they differ exactly at DST changes: "a `Duration` will add an exact number of seconds, thus a duration of one day is always exactly 24 hours. By contrast, a `Period` will add a conceptual day, trying to maintain the local time" [Doc: Java 25 API, Period](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/Period.html). In the lab, March 29, 2026 in Berlin lasts 23 hours (`Duration.between` of its two midnights is `PT23H`, and `ChronoUnit.HOURS.between` is 23) and still `Period.between` of the two dates is `P1D`; from 18:00 the evening before, `plus(Period.ofDays(1))` lands on 18:00 and `plus(Duration.ofDays(1))` on 19:00 [Lab: JavaTimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s09/JavaTimeTest.java). The same rule decides offsets far from the starting point: an `OffsetDateTime` at +02:00 in July is still +02:00 six months later, while the same instant as a Berlin `ZonedDateTime` moves to +01:00 in January [Lab: JavaTimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s09/JavaTimeTest.java). That is why a future local appointment is stored with its zone ID, not with today's offset.

**`DateTimeFormatter`: immutable, and strict only if asked.** "This class is immutable and thread-safe" [Doc: Java 25 API, DateTimeFormatter](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/format/DateTimeFormatter.html), so one constant can serve every thread; in the lab, eight threads sharing one formatter all round-trip 2,000 dates correctly (an invariant over every result) [Lab: InvoiceDatesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s09/InvoiceDatesTest.java). The built-in ISO formatters use the `STRICT` resolver style, but `ofPattern` uses `SMART` [Doc: Java 25 API, DateTimeFormatter](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/format/DateTimeFormatter.html), which for the ISO calendar "will ensure that the day-of-month is from 1 to 31, converting any value beyond the last valid day-of-month to be the last valid day-of-month", while `STRICT` "will ensure that the day-of-month is valid for the year-month, rejecting invalid values" [Doc: Java 25 API, ResolverStyle](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/format/ResolverStyle.html). In the lab, `ofPattern("uuuu-MM-dd")` turns `2026-02-30` into February 28, the same pattern with `STRICT` throws `DateTimeParseException` ("Invalid date 'FEBRUARY 30'"), and `LocalDate.parse("2026-02-30")` with the default ISO formatter throws too [Lab: JavaTimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s09/JavaTimeTest.java). The pattern letter matters with `STRICT`: `u` is the year and `y` is the "year-of-era" [Doc: Java 25 API, DateTimeFormatter](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/format/DateTimeFormatter.html), and a year-of-era cannot be resolved strictly without an era (`G`), so `ofPattern("yyyy-MM-dd")` with `STRICT` rejects even the valid `2026-02-28` ("Unable to obtain LocalDate ... YearOfEra=2026") [Lab: JavaTimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s09/JavaTimeTest.java). Use `uuuu` with `STRICT`. Locale-sensitive patterns (month names, `ofLocalizedDate`) are [06 §10](06-java-exceptions-strings-io.md#10-internationalization-locale-resourcebundle-and-locale-sensitive-formatting)'s.

**`Clock`: "now" as a dependency.** Every `now()` without arguments "uses the system clock in the default time zone", and the class documentation's advice is direct: "best practice for applications is to pass a `Clock` into any method that requires the current instant and time-zone", so that a `fixed` or `offset` clock can be used in tests [Doc: Java 25 API, Clock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/Clock.html). A `Clock` carries an instant source and a zone, and `withZone` changes only the zone: in the lab, one fixed clock at 23:30 UTC on November 30 gives `LocalDate.now` of November 30 in UTC and in Bogotá and December 1 in Tokyo, with the same `instant()` throughout [Lab: JavaTimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s09/JavaTimeTest.java). "Today" is a question about a place, never only about a moment.

**Converting at the boundary.** Java 8 added bridge methods to the old classes rather than removing them: `Date.from(Instant)` and `Date.toInstant()`, `GregorianCalendar.from(ZonedDateTime)` and `toZonedDateTime()`, `TimeZone.toZoneId()` and `getTimeZone(ZoneId)` (each `@since 1.8`) [Src: JDK 25, java.util.Date](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/Date.java) [Src: JDK 25, java.util.GregorianCalendar](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/GregorianCalendar.java) [Src: JDK 25, java.util.TimeZone](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/TimeZone.java). The conversion keeps the instant but not always the precision: "`Instant` uses a precision of nanoseconds, whereas `Date` uses a precision of milliseconds. The conversion will truncate any excess precision", and an instant outside `Date`'s range throws `IllegalArgumentException` [Doc: Java 25 API, Date](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/Date.html). In the lab, a millisecond instant survives `Date.from(...).toInstant()` unchanged, an instant with nanoseconds comes back truncated to `.123`, and a Berlin `ZonedDateTime` survives `GregorianCalendar.from(...).toZonedDateTime()` with its zone [Lab: JavaTimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s09/JavaTimeTest.java). The legacy `java.sql.Timestamp` and its asymmetric `equals` with `Date` are [02 §3](02-java-equality-immutability-records.md#3-equality-across-a-class-hierarchy)'s; how JDBC and JPA map `java.time` types to columns is [22](22-jdbc-and-connection-pooling.md)'s and [23](23-jpa-hibernate-fundamentals.md)'s, and what a PostgreSQL `timestamptz` stores is [26](26-postgresql-internals.md)'s.

**The tz database inside the JDK.** Zone rules are data, not code. "The Java virtual machine has a default provider that provides zone rules for the time-zones defined by IANA Time Zone Database (TZDB)" [Doc: Java 25 API, ZoneRulesProvider](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/zone/ZoneRulesProvider.html); in the JDK 25 image used by the lab it is the file `lib/tzdb.dat`, and `ZoneRulesProvider.getVersions("Europe/Berlin")` reports the TZDB version it was built from (a year and a letter) [Lab: JavaTimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s09/JavaTimeTest.java). When a government changes its DST rules, an old JDK keeps computing the old offsets until the JDK is updated. Oracle "recommends that you use the latest ... JDK or JRE update release as the preferred means of delivering ... timezone data updates", and provides the TZUpdater tool for runtimes that cannot be updated [Doc: Oracle, TZUpdater README](https://www.oracle.com/java/technologies/javase/tzupdater-readme.html).

### Code

The approach: compute "today" from an injected `Clock` in the customer's zone, keep payment terms as a `Period` so the cutoff keeps its wall-clock time, and parse and format through one strict, shared formatter.
1. The constructor takes a `Clock`, so the class never reads the system clock or the default zone, and tests pass `Clock.fixed`.
2. `issueDate` asks the clock for the date in the customer's `ZoneId`.
3. `dueAt` adds the terms to the date first and attaches the zone last, so a DST change between the two dates does not move the cutoff.
4. `ISSUE_DATE` uses `uuuu` and `ResolverStyle.STRICT`, so an impossible date is an error instead of a silent correction.

```java
package dev.interview.javalanguage.m07.s09;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.Period;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.Objects;

// Business dates for invoices. "Today" is computed from an injected Clock in the customer's zone, never
// from the server's default zone, and dates travel as text through one immutable, thread-safe formatter.
public final class InvoiceDates {

    // uuuu is the proleptic year; with STRICT, 2026-02-30 is rejected instead of becoming 2026-02-28.
    private static final DateTimeFormatter ISSUE_DATE =
            DateTimeFormatter.ofPattern("uuuu-MM-dd").withResolverStyle(ResolverStyle.STRICT);

    private final Clock clock;

    public InvoiceDates(Clock clock) {
        this.clock = Objects.requireNonNull(clock);
    }

    public LocalDate issueDate(ZoneId customerZone) {
        return LocalDate.now(clock.withZone(customerZone));
    }

    // Payment terms are a date-based Period: the cutoff stays at the same wall-clock time across DST changes.
    public ZonedDateTime dueAt(LocalDate issueDate, Period terms, LocalTime cutoff, ZoneId customerZone) {
        return issueDate.plus(terms).atTime(cutoff).atZone(customerZone);
    }

    public static String format(LocalDate date) {
        return ISSUE_DATE.format(date);
    }

    public static LocalDate parse(String text) {
        return LocalDate.parse(text, ISSUE_DATE);
    }
}
```
<sub>Source: [labs/java-language/src/main/java/dev/interview/javalanguage/m07/s09/InvoiceDates.java](../labs/java-language/src/main/java/dev/interview/javalanguage/m07/s09/InvoiceDates.java)</sub>

In the lab, with a fixed clock at 00:30 UTC on December 1, `issueDate(America/Bogota)` is November 30 whether the JVM's default zone is UTC or `America/Bogota`, and `issueDate(Asia/Tokyo)` is December 1; `dueAt(2026-03-15, P30D, 23:59, Europe/Berlin)` is April 14 at 23:59+02:00, after the March change; `parse("2026-02-30")` throws `DateTimeParseException` [Lab: InvoiceDatesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s09/InvoiceDatesTest.java). Spring users get the same testability by declaring a `Clock` bean and injecting it; the class itself needs no framework.

#### Legacy

The Java 7 version that caused the incident above. Each `SimpleDateFormat` takes the default zone when it is constructed and is lenient by default, and the instance is not thread-safe, so the class must not be shared between threads either.

```java
package dev.interview.javalanguage.m07.s09;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Date;

// Java 7 style. The SimpleDateFormat takes the JVM's default zone when it is created and is lenient by
// default; it is also not thread-safe, so an instance of this class must not be shared between threads.
public final class LegacyInvoiceDates {

    private final SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd");

    public String issueDate(Date now) {
        return format.format(now);
    }

    public Date parse(String text) throws ParseException {
        return format.parse(text);
    }
}
```
<sub>Source: [labs/java-language/src/main/java/dev/interview/javalanguage/m07/s09/LegacyInvoiceDates.java](../labs/java-language/src/main/java/dev/interview/javalanguage/m07/s09/LegacyInvoiceDates.java)</sub>

In the lab, the same instant gives `2026-11-30` or `2026-12-01` depending on the default zone at construction, and `parse("2026-02-30")` returns March 2 [Lab: InvoiceDatesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s09/InvoiceDatesTest.java). Migrating it means replacing `Date` with a `Clock` and a `ZoneId`, and the formatter with a `DateTimeFormatter` constant; where old interfaces still demand `Date` or `Calendar`, convert at that boundary only, as [Ex07.1](#ex07-1) asks.

### Failure modes and operations

- **DST double runs and skipped runs.** A job scheduled at a local time inside the gap or the overlap runs at a shifted time in spring and can fire twice in autumn, depending on how the scheduler maps the local time to instants [Lab: JavaTimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s09/JavaTimeTest.java). The full incident, with its diagnosis, is [Q07.24](#q07-24). What shows it: job-run records with two entries, or none, on the two change dates of the year.
- **`LocalDateTime.now()` stored and read in another zone.** A `LocalDateTime` carries no zone [Doc: Java 25 API, LocalDateTime](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/LocalDateTime.html), so a value written by a server in one zone and read by a service in another is silently off by the difference, and ordering events by it breaks twice a year. Store instants (`Instant`, or `OffsetDateTime` at the database boundary) for "when did it happen", and `LocalDate` or `LocalDateTime` plus a `ZoneId` for "what did the user ask for".
- **A shared `SimpleDateFormat`.** A `static` formatter used by many request threads violates its documented contract ("must be synchronized externally") [Doc: Java 25 API, SimpleDateFormat](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/text/SimpleDateFormat.html). The documentation promises nothing for concurrent use, so wrong dates and exceptions from inside `parse` are both possible, and a single-threaded test never shows them. Replace it with a `DateTimeFormatter` constant.
- **A mutable `Date` as a key or a field.** A `Date` changed after it was put in a `HashMap` cannot be found again, by itself or by an equal new `Date`, while the entry is still there [Lab: LegacyDateTimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s09/LegacyDateTimeTest.java); the same mutability leaks through "immutable" objects that hold a `Date` ([02 §5](02-java-equality-immutability-records.md#5-immutability)).
- **The server's default zone as an input.** `TimeZone.getDefault()`, `ZoneId.systemDefault()` and every argument-less `now()` read one JVM-wide default: `ZoneId.systemDefault()` queries `TimeZone.getDefault()`, which uses the `user.timezone` system property if set and otherwise the platform time zone it detects, falling back to GMT [Doc: Java 25 API, TimeZone](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/TimeZone.html) [Doc: Java 25 API, ZoneId](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/ZoneId.html), so a new host or container image changes it [Lab: InvoiceDatesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s09/InvoiceDatesTest.java). The incident below is this failure.
- **An outdated tz database.** The JDK computes offsets from its own `tzdb.dat`, so a country's rule change takes effect only after a JDK update (or TZUpdater) reaches the runtime [Doc: Java 25 API, ZoneRulesProvider](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/zone/ZoneRulesProvider.html) [Doc: Oracle, TZUpdater README](https://www.oracle.com/java/technologies/javase/tzupdater-readme.html). A container image pinned to an old JDK keeps the old rules; log `ZoneRulesProvider.getVersions(...)` at start-up so the version is visible.

Configuration: the JVM's default zone (`user.timezone`, or the operating system's zone) should be set deliberately, usually to UTC on servers, and then not relied on by business code. Observability: log timestamps as `Instant` (UTC, ISO-8601) so logs from different zones sort together; alert on scheduled jobs with zero or two runs per period. Deployment: a move between hosts, containers or regions changes the default zone; a test at the day boundary with a fixed `Clock` and a non-UTC zone catches the code that depends on it.

> [!IMPORTANT]
> **Production scenario: invoices issued late in the evening carry the next day's date.** *As the interviewer frames it:* "After we moved our billing service from VMs in Bogotá to Kubernetes, finance found invoices dated one day late. Only invoices created after 19:00 local time are wrong, and they are wrong by exactly one day. Totals, customers and amounts are all correct. Nothing in the code changed."
> **Reasoning.** "Nothing changed in the code, only the hosts" points at an input the code does not show: the JVM's default zone. The 19:00 boundary is the evidence: 19:00 in Bogotá (UTC-5) is midnight UTC, so the shift starts exactly where the offset says it would, and the old VMs ran with `America/Bogota` while the container image defaults to UTC. The code formats `new Date()` with a `SimpleDateFormat`, which takes the default zone at construction; in the lab the same instant formats as `2026-11-30` on a Bogotá JVM and `2026-12-01` on a UTC JVM [Lab: InvoiceDatesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s09/InvoiceDatesTest.java). Setting `-Duser.timezone=America/Bogota` on the pods hides the bug again, but breaks the day you add a customer in another zone. The fix is to make the zone part of the business rule: compute the issue date as `LocalDate.now(clock.withZone(customerZone))`, with the customer's `ZoneId` from their account and a `Clock` injected [Doc: Java 25 API, Clock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/Clock.html), as `InvoiceDates` does, which gives November 30 under either default [Lab: InvoiceDatesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s09/InvoiceDatesTest.java). Prevention: forbid argument-less `now()` and `new Date()` in business code (an ArchUnit or static-analysis rule, [52](52-ddd-and-clean-architecture.md)); keep a test with a fixed clock just after midnight UTC and a non-UTC customer; correct the affected invoices from their creation instants, which were stored correctly.

> [!NOTE]
> **Version notes.** Java 1.0: `java.util.Date` [Src: JDK 25, java.util.Date](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/Date.java). Java 1.1: `Calendar`, `GregorianCalendar`, `TimeZone`, `SimpleTimeZone` and `SimpleDateFormat`, and `Date`'s field methods `[Deprecated since Java 1.1 — use Calendar]` [Doc: Java 25 API, Date](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/Date.html). Java 8: `java.time` [Final since Java 8, JEP 150](https://openjdk.org/jeps/150), plus the bridge methods on the old types (`@since 1.8`); before it, the third-party Joda-Time library, which JEP 150 names as the basis of the new API. Java 25 (default): the same API; `Date`, `Calendar`, `TimeZone` and `SimpleDateFormat` carry no class-level `@Deprecated` [Src: JDK 25, java.util.Calendar](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/Calendar.java), so existing code compiles without warnings, and new code should still not use them.

### Best practices and anti-patterns

- Use `java.time` types in all new code and convert to `Date` or `Calendar` only at the edge where an old API demands them, because the old types are mutable and the new ones are "immutable and thread-safe" [Doc: Java 25 API, java.time](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/package-summary.html).
- Inject a `Clock` into anything that asks for "now", because the class documentation calls it the best practice and it is the only way to test the day boundary and DST [Doc: Java 25 API, Clock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/Clock.html).
- Pass a `ZoneId` explicitly wherever a business date is computed, because "today" depends on the place [Lab: JavaTimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s09/JavaTimeTest.java).
- Store "when it happened" as an `Instant` (UTC), and "what the user scheduled" as a local date-time plus its `ZoneId`, because a fixed offset stored today is wrong for a date on the other side of a DST change [Lab: JavaTimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s09/JavaTimeTest.java).
- Use `Period` for calendar amounts (terms, subscriptions, "one day later at the same time") and `Duration` for elapsed time (timeouts, SLAs), because they differ by an hour on a DST day [Doc: Java 25 API, Period](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/Period.html).
- Keep `DateTimeFormatter`s as `static final` constants, and use `uuuu` with `ResolverStyle.STRICT` for input you validate, because `ofPattern` alone clamps impossible dates [Lab: JavaTimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s09/JavaTimeTest.java).
- Compute recurring month-end dates from the original start date, not from the previous result, because `plusMonths` clamps and the clamped day sticks [Lab: JavaTimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s09/JavaTimeTest.java).
- **Security:** Validate zone IDs that come from users with `ZoneId.of`, which rejects unknown IDs, never with `TimeZone.getTimeZone`, which turns any string into GMT [Lab: LegacyDateTimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s09/LegacyDateTimeTest.java), because a typo or a hostile ID then silently becomes GMT and shifts every time computed for that user instead of failing the request; and compare token expiry times as `Instant`s from a trusted `Clock`, never from a timestamp the client sends, because a client that supplies the current time can keep its own expired token valid.

### Misconceptions and traps

- *"A `Date` stores a time zone."* It stores milliseconds since the epoch; `toString` formats them in the JVM's default zone at the moment it is called [Lab: LegacyDateTimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s09/LegacyDateTimeTest.java). The myth comes from that `toString`, which prints a zone abbreviation.
- *"`LocalDateTime` is a point in time."* It is a wall-clock reading with no zone, and "cannot represent an instant on the time-line without additional information" [Doc: Java 25 API, LocalDateTime](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/LocalDateTime.html). The name sounds more precise than `LocalDate`, and in a single-zone system the difference never shows.
- *"A day is always 24 hours."* In zones with DST, one day a year has 23 hours and one has 25: Berlin's March 29, 2026 lasts `PT23H` [Lab: JavaTimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s09/JavaTimeTest.java). The myth survives because servers usually run in UTC, which has no DST.
- *"`Duration.ofDays(1)` and `Period.ofDays(1)` are the same."* Added to a `ZonedDateTime` across a gap, one gives 19:00 and the other 18:00 [Lab: JavaTimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s09/JavaTimeTest.java). Both print as "one day", and on `LocalDate` or in UTC they agree.
- *"`yyyy` is the year."* In `DateTimeFormatter` it is the year-of-era; `u` is the year, and with `STRICT` only `uuuu` parses without an era [Lab: JavaTimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s09/JavaTimeTest.java). The habit comes from `SimpleDateFormat`, where `yyyy` was the normal choice.
- *"`DateTimeFormatter` rejects invalid dates."* Only when the resolver style is `STRICT`, as in the predefined ISO formatters; a formatter from `ofPattern` is `SMART` and turns February 30 into February 28 [Lab: JavaTimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s09/JavaTimeTest.java). People test with `LocalDate.parse(text)`, which uses the strict ISO formatter, and assume a custom pattern behaves the same.

Questions that drill this section: [Q07.22](#q07-22) for the legacy types and their replacements, [Q07.23](#q07-23) for choosing a `java.time` type, and [Q07.24](#q07-24) for the DST double-run incident; [Ex07.1](#ex07-1) migrates a legacy billing calendar.

## 10. Migration paths from Java 8 to 25
### The problem it solves

A payments service runs on Java 8 with Spring Boot 2.7, which "requires Java 8" [Doc: Spring Boot 2.7.0, System Requirements](https://github.com/spring-projects/spring-boot/blob/v2.7.0/spring-boot-project/spring-boot-docs/src/docs/asciidoc/getting-started/system-requirements.adoc). The team wants Spring Boot 3, which "requires Java 17" [Doc: Spring Boot 3.0.0, System Requirements](https://github.com/spring-projects/spring-boot/blob/v3.0.0/spring-boot-project/spring-boot-docs/src/docs/asciidoc/getting-started/system-requirements.adoc), so the JDK has to move first. Someone changes the base image to the newest JDK, the build stays green, and the upgrade then fails in three different places, each later and more expensive than the one before:

- **At compile time**, once the build really targets the new release: code that uses `javax.xml.bind` `[Removed in Java 11]` [Doc: JEP 320](https://openjdk.org/jeps/320) compiles with `--release 8` and fails with `--release 11` (`compiler.err.doesnt.exist`), because that package left the JDK [Lab: RemovedApisTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s10/RemovedApisTest.java).
- **At start-up**, before `main`: a launch script that still passes `-XX:+UseConcMarkSweepGC` (the CMS collector, `[Removed in Java 14]` [Doc: JEP 363](https://openjdk.org/jeps/363)) stops the JVM with `Unrecognized VM option 'UseConcMarkSweepGC'`, and so does `-Djava.security.manager=allow` (the Security Manager cannot be enabled since Java 24 [Doc: JEP 486](https://openjdk.org/jeps/486)) [Lab: LauncherRemovalsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s10/LauncherRemovalsTest.java).
- **At run time**, only when a code path is reached: a JAR compiled for Java 21 that calls `Thread.suspend()` `[Removed in Java 23]` [Doc: JDK 23 release notes](https://www.oracle.com/java/technologies/javase/23-relnote-issues.html) loads fine on JDK 25 and throws `NoSuchMethodError` on the call, and a class compiled for Java 8 that calls `javax.xml.bind.DatatypeConverter` throws `NoClassDefFoundError` [Lab: RemovedApisTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s10/RemovedApisTest.java). The start-up variant, with deep reflection into the JDK, is [Q07.25](#q07-25).

None of these is a bug in the new JDK. Each one was announced releases earlier by a deprecation, and each one can be found before production with the JDK's own tools. This section is the map of what changed between the LTS releases and the procedure that turns those three late failures into early, cheap ones.

### Mental model

Think of an upgrade as **three gates** a change has to pass, each catching a different kind of problem:
1. **The compiler**, which checks your source against the API of the release you compile for (`--release N`, [01 §1](01-java-oop-fundamentals.md#1-how-java-runs)). It catches APIs that no longer exist, but only in your own code, and only if you compile against the new release.
2. **The launcher**, which checks the command line: options and `-XX` flags the new JVM no longer accepts.
3. **Run time**, which catches everything else, and only on the code paths that execute: removed methods and classes in libraries you did not recompile, JDK internals now closed to reflection ([§7](#7-the-module-system-jpms)), and changed defaults that raise no error at all.

The JDK's analysis tools move problems from gate 3 to gate 1: `jdeps` and `jdeprscan` read class files, including your dependencies' JARs, and report what will fail before anything runs. Deprecation warnings do the same across time: a feature is usually deprecated, then deprecated for removal, sometimes made to throw, and only then removed, so each step is a warning you can act on.

```mermaid
flowchart TD
    A["Build on the new JDK, still with --release of the old one"] --> B["Run jdeps --jdk-internals, jdeps --missing-deps and jdeprscan --for-removal on the app and every dependency JAR"]
    B --> C{"Findings?"}
    C -- yes --> D["Upgrade the library or replace the API, still on the old --release"]
    D --> B
    C -- no --> E["Raise --release to the new version and fix compile errors"]
    E --> F["Run the test suite, then a canary with production launch options"]
    F --> G{"Healthy?"}
    G -- no --> D
    G -- yes --> H["Next LTS step"]
```

What to notice: compiling and running are separate gates, so the loop changes one thing at a time. The runtime moves first while the bytecode target stays old, which keeps a rollback cheap; only then does `--release` move, and only then the next LTS.

### How it actually works

**What each LTS step removed or changed.** Every removal below went through an announced deprecation first; the table groups them by the LTS step in which a team meets them. Each row is checked against its JEP or the release notes of the release named.

| LTS step | Removed or changed (release) | Basis |
|---|---|---|
| 8 → 11 | The Java EE and CORBA modules: `java.xml.ws` (JAX-WS), `java.xml.bind` (JAXB), `java.activation`, `java.xml.ws.annotation` (Common Annotations), `java.corba`, `java.transaction`, their aggregator `java.se.ee` and the tools `wsgen`, `wsimport`, `schemagen`, `xjc` (11). The module system and the encapsulation of JDK internals start in 9 ([§7](#7-the-module-system-jpms)) | [Doc: JEP 320](https://openjdk.org/jeps/320) |
| 11 → 17 | Pack200 tools and API (14); the CMS garbage collector (14); the Nashorn JavaScript engine and `jjs` (15); internals strongly encapsulated by default (16) and `--illegal-access` obsolete (17), [§7](#7-the-module-system-jpms) and [Q07.25](#q07-25); RMI Activation (17); the Security Manager and the Applet API deprecated for removal (17) | [Doc: JEP 367](https://openjdk.org/jeps/367) [Doc: JEP 363](https://openjdk.org/jeps/363) [Doc: JEP 372](https://openjdk.org/jeps/372) [Doc: JEP 396](https://openjdk.org/jeps/396) [Doc: JEP 403](https://openjdk.org/jeps/403) [Doc: JEP 407](https://openjdk.org/jeps/407) [Doc: JEP 411](https://openjdk.org/jeps/411) [Doc: JEP 398](https://openjdk.org/jeps/398) |
| 17 → 21 | UTF-8 as the default charset (18, [06 §7](06-java-exceptions-strings-io.md#7-unicode-and-charsets-char-code-points-and-encodings)); finalization deprecated for removal (18, [01 §7](01-java-oop-fundamentals.md#7-inheritance-composition-and-object)); `Thread.stop()`, `suspend()` and `resume()` changed to throw `UnsupportedOperationException` (20); warnings when an agent is loaded dynamically into a running JVM (21) | [Doc: JEP 400](https://openjdk.org/jeps/400) [Doc: JEP 421](https://openjdk.org/jeps/421) [Doc: JDK 20 release notes](https://www.oracle.com/java/technologies/javase/20-relnote-issues.html) [Doc: JEP 451](https://openjdk.org/jeps/451) |
| 21 → 25 | `Thread.suspend()`/`resume()` and `ThreadGroup.suspend()`/`resume()`/`stop()` removed (23); the Security Manager permanently disabled (24); a warning on the first use of any memory-access method of `sun.misc.Unsafe` (24); the 32-bit x86 port removed (25) | [Doc: JDK 23 release notes](https://www.oracle.com/java/technologies/javase/23-relnote-issues.html) [Doc: JEP 486](https://openjdk.org/jeps/486) [Doc: JEP 498](https://openjdk.org/jeps/498) [Doc: JEP 503](https://openjdk.org/jeps/503) |

JEP 320 also explains why many teams first met the JAXB removal on Java 9, not 11: in JDK 9 the deprecated modules were still in the runtime image but "were not resolved when compiling or running code on the class path", so class-path code had to add them with `--add-modules` or deploy standalone versions; in Java SE 11 "their classes will not exist in the JDK runtime image" [Doc: JEP 320](https://openjdk.org/jeps/320). The language changes between the same LTS releases are [§1](#1-the-release-model-cadence-lts-and-preview-features)'s map. The Applet API is removed in JDK 26, not 25 [Doc: JEP 504](https://openjdk.org/jeps/504), and the garbage-collector defaults and tuning flags that changed over the same span are [09 § 4](09-jvm-garbage-collection.md#4-hotspot-collectors-and-how-the-jvm-picks-one)'s.

**Gate 1: the compiler, and only with `--release`.** `--release N` checks every call against release N's API, while `-source`/`-target` alone compile against the JDK's own, newer API ([01 §1](01-java-oop-fundamentals.md#1-how-java-runs)). That is the switch that turns a removal into a compile error. In the lab, the same `HexCodec` that calls `javax.xml.bind.DatatypeConverter.printHexBinary` compiles with `--release 8` and fails with `--release 11` with `compiler.err.doesnt.exist` [Lab: RemovedApisTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s10/RemovedApisTest.java). A method still present but deprecated for removal compiles with a warning instead: a call to `Thread.stop()` `[Deprecated for removal since Java 18 — use Thread.interrupt]` [Doc: JDK 18 release notes](https://www.oracle.com/java/technologies/javase/18-relnote-issues.html) compiled with `--release 21` reports `compiler.warn.has.been.deprecated.for.removal` [Lab: RemovedApisTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s10/RemovedApisTest.java). That warning is the one to treat as an error in the build: a removal warning means "deprecated" in the form "terminally deprecated", the last stage before removal ([VERSIONS status vocabulary](../VERSIONS.md)). The gate only sees your own source: a dependency JAR is never recompiled, so its calls are checked at gate 3.

**Gate 2: the launcher.** The JDK 25 `java` man page sorts retired options into three groups: deprecated options are "accepted and acted upon", obsolete ones are "accepted but ignored", and removed ones "result in an error" [Doc: java man page, JDK 25](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html). The same option can move through all three. In the lab on JDK 25:
- `--illegal-access=permit` is obsolete: the JVM starts and prints `Ignoring option --illegal-access=permit; support was removed in 17.0` [Lab: LauncherRemovalsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s10/LauncherRemovalsTest.java);
- `-XX:+UseConcMarkSweepGC` is gone: the JVM exits before `main` with `Unrecognized VM option 'UseConcMarkSweepGC'` [Lab: LauncherRemovalsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s10/LauncherRemovalsTest.java). When JDK 14 removed CMS, using the option only produced a warning ("Ignoring option UseConcMarkSweepGC; support was removed in …") and the VM continued with the default collector [Doc: JEP 363](https://openjdk.org/jeps/363); a script that has been "fine with a warning" for years therefore fails the day the option expires;
- `-Djava.security.manager=allow` stops the JVM with `java.lang.Error: A command line option has attempted to allow or enable the Security Manager. Enabling a Security Manager is not supported.`, and calling `System.setSecurityManager` at run time throws `UnsupportedOperationException` ("Setting a Security Manager is not supported") [Doc: JEP 486](https://openjdk.org/jeps/486) [Lab: LauncherRemovalsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s10/LauncherRemovalsTest.java).

Options reach the JVM from more places than the start script: `JAVA_TOOL_OPTIONS` and `JDK_JAVA_OPTIONS` in a container's environment, a Helm chart, a buildpack's defaults. The lab's child JVM removes `JAVA_TOOL_OPTIONS`, `_JAVA_OPTIONS` and `JDK_JAVA_OPTIONS` before it starts, because the container the lab runs in sets them and the child JVM would print a `Picked up …` line for each ([the labs' shared `ChildJvm`](../labs/test-support/src/main/java/dev/interview/testsupport/ChildJvm.java)); an upgrade has to search every one of these places for retired options.

**Gate 3: run time.** What the JVM does with code compiled for an older release depends on how far the API has gone through its lifecycle, and `Thread` shows every stage:
- *Deprecated, still working.* `Thread.stop()` has been deprecated since 1.2; JDK 25 marks it `@Deprecated(since="1.2", forRemoval=true)` [Src: JDK 25, Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java) [Lab: RemovedApisTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s10/RemovedApisTest.java).
- *Degraded.* Since JDK 20, "the ability to 'stop' a thread with the `Thread.stop()` method has been removed … The method has been changed to throw `UnsupportedOperationException`" [Doc: JDK 20 release notes](https://www.oracle.com/java/technologies/javase/20-relnote-issues.html). The class still links, and the failure appears only when the call runs: in the lab, a `Worker` compiled with `--release 21` throws `UnsupportedOperationException` from `halt` on JDK 25 [Lab: RemovedApisTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s10/RemovedApisTest.java).
- *Removed.* `Thread.suspend()` and `resume()` were degraded the same way in JDK 20 [Doc: JDK 20 release notes](https://www.oracle.com/java/technologies/javase/20-relnote-issues.html), and JDK 23 removed them: "Code using these methods that is compiled to older releases will now throw `NoSuchMethodError` instead of `UnsupportedOperationException` if executed on JDK 23 or newer" [Doc: JDK 23 release notes](https://www.oracle.com/java/technologies/javase/23-relnote-issues.html). In the lab, the same `Worker` throws `NoSuchMethodError: 'void java.lang.Thread.suspend()'` from `pause` [Lab: RemovedApisTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s10/RemovedApisTest.java).
- *Removed with its whole module.* A class compiled for Java 8 that calls JAXB loads on JDK 25 and throws `NoClassDefFoundError: javax/xml/bind/DatatypeConverter` the first time the method runs [Lab: RemovedApisTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s10/RemovedApisTest.java).

Two other run-time classes of failure are covered where they live: deep reflection into JDK internals throws `InaccessibleObjectException` unless a package is opened ([§7](#7-the-module-system-jpms), [Q07.25](#q07-25)), and changed defaults fail silently, with no exception at all: text written with the platform charset before Java 18 and read with UTF-8 after ([Q06.22](06-java-exceptions-strings-io.md#q06-22)), and dates and numbers formatted with different locale data ([06 §10](06-java-exceptions-strings-io.md#10-internationalization-locale-resourcebundle-and-locale-sensitive-formatting)).

**Finding problems before running: `jdeps` and `jdeprscan`.** Both read class files and JARs, so they also see the dependencies nobody recompiles.
- `jdeps --jdk-internals` "finds class-level dependences in the JDK internal APIs" [Doc: jdeps man page, JDK 25](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jdeps.html). In the lab, a class that reads `sun.misc.Unsafe` through reflection is reported as `legacy.OffHeap -> sun.misc.Unsafe JDK internal API (jdk.unsupported)`, and the full output adds a "Suggested Replacement" table that points `sun.misc.Unsafe` at JEP 260 [Lab: UpgradeCheckTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s10/UpgradeCheckTest.java).
- `jdeps --missing-deps` "finds missing dependences" [Doc: jdeps man page, JDK 25](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jdeps.html): run on JDK 25 against the Java 8 `HexCodec`, it prints `legacy.HexCodec -> javax.xml.bind.DatatypeConverter not found` [Lab: UpgradeCheckTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s10/UpgradeCheckTest.java). It works at class level, so a removed *method* in a class that still exists, such as `Thread.suspend`, does not show up here.
- `jdeprscan` is a "static analysis tool that scans a jar file (or some other aggregation of class files) for uses of deprecated API elements", and `--for-removal` "limits scanning or listing to APIs that are deprecated for removal" [Doc: jdeprscan man page, JDK 25](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jdeprscan.html). In the lab it reports `class legacy/Shutdown uses deprecated method java/lang/Thread::stop()V (forRemoval=true)` and the same for `Runtime::runFinalization()V` [Lab: UpgradeCheckTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s10/UpgradeCheckTest.java).

`jdeps` is also available inside a Java program as a `java.util.spi.ToolProvider`, which is how the code below runs it in a build or a test; `jdeprscan` has no `ToolProvider` in JDK 25 and runs as a process [Lab: UpgradeCheckTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s10/UpgradeCheckTest.java). What neither tool sees: a class named in a string and loaded by reflection, an `--add-opens` that is missing, a launcher option, and a default that changed.

**Multi-release JARs: one library for several JDKs.** A library cannot choose its users' JDK, so it may need different code for different releases. A multi-release JAR [Final since Java 9, JEP 238](https://openjdk.org/jeps/238) has the main manifest attribute `Multi-Release: true`, base entries, and versioned entries under `META-INF/versions/N`; "a versioned entry, with a version n, 8 < n, in the `META-INF/versions/{n}` directory overrides the base entry as well as any entry with a version number i where 8 < i < n" [Doc: Java 25 API, JarFile](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/jar/JarFile.html). In the lab, a JAR with a base `app/runtime.txt` and versions 17 and 27 serves `17` on JDK 25, `base` for version 11, and `27` for version 27 [Lab: MultiReleaseJarTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s10/MultiReleaseJarTest.java). The selection is opt-in: "by default, a `JarFile` for a multi-release jar file is configured to process the multi-release jar file as if it were a plain (unversioned) jar file" [Doc: Java 25 API, JarFile](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/jar/JarFile.html), so `new JarFile(file)` reads `base` while a `URLClassLoader` over the same JAR reads `META-INF/versions/17/app/runtime.txt` [Lab: MultiReleaseJarTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s10/MultiReleaseJarTest.java). A tool that inspects JARs with the plain constructor (a scanner, a shading plugin) sees different classes from the ones the JVM loads; `jdeps --multi-release <version>` chooses the version it analyzes [Doc: jdeps man page, JDK 25](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jdeps.html).

**What is not a Java change: `javax` → `jakarta`.** JEP 320 removed the Java EE APIs from the JDK in 11; it did not rename anything. The rename came from the Eclipse Foundation's Jakarta EE: the goal of Jakarta EE 9 was "a set of specifications functionally similar to Jakarta EE 8 but in the new Jakarta EE 9 namespace `jakarta.*`" [Doc: Jakarta EE 9 Release Plan](https://github.com/jakartaee/platform/blob/gh-pages/jakartaee9/JakartaEE9ReleasePlan.md). Spring Boot 3.0 moved to it at the same time as it raised its Java baseline: it requires Java 17 and supports Servlet 5.0 containers such as Tomcat 10.0 and "Undertow 2.2 (Jakarta EE 9 variant)" [Doc: Spring Boot 3.0.0, System Requirements](https://github.com/spring-projects/spring-boot/blob/v3.0.0/spring-boot-project/spring-boot-docs/src/docs/asciidoc/getting-started/system-requirements.adoc). So a Spring Boot 2 application on Java 17 still imports `javax.servlet` and `javax.persistence`, and the imports change when Boot changes, whatever the JDK. Spring Boot 4.1 "requires at least Java 17 and is compatible with versions up to and including Java 27" [Doc: Spring Boot 4.1.2, System Requirements](https://github.com/spring-projects/spring-boot/blob/v4.1.2/documentation/spring-boot-docs/src/docs/antora/modules/ROOT/pages/system-requirements.adoc). The `javax` packages that are part of Java SE stayed in the JDK: on JDK 25, `javax.sql.DataSource` is in module `java.sql` and `javax.crypto.Cipher` in `java.base`, while no `java.xml.bind` module exists [Lab: RemovedApisTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s10/RemovedApisTest.java). The application-level migration (imports, starters, configuration properties) is [20](20-spring-boot-autoconfiguration-and-config.md)'s, and setting `maven.compiler.release` in the build is [48](48-build-maven-and-gradle.md)'s.

### Code

The approach: make the gate-1 check for dependencies a test that runs on every build of the upgrade branch, using `jdeps` through its `ToolProvider`, so a JAR that uses a JDK internal or a removed class fails the build instead of a canary (a first deployment to a small share of production traffic, compared with the old version before the rest follows, [50](50-cicd-and-jenkins.md)).
1. `withJdkTools` looks up `jdeps` with `ToolProvider.findFirst`, and fails with a clear message on a runtime image that lacks it; the constructor takes any `ToolProvider`, so the class depends on an interface it does not create.
2. `dependencyLines` runs one `jdeps` option on a directory or JAR, fails on a non-zero exit code, and keeps only the indented per-class lines, with the column padding collapsed to single spaces.
3. `internalApiUses` keeps the lines that name a JDK internal API (`--jdk-internals`); `missingClasses` keeps the lines that end in `not found` (`--missing-deps`).
4. Run it on the **target** JDK: `jdeps` reports what the JDK it runs on lacks or hides.

```java
package dev.interview.javalanguage.m07.s10;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.spi.ToolProvider;
import java.util.stream.Stream;

// Runs jdeps on compiled classes before a JDK upgrade and keeps only the lines that need action: uses of
// JDK-internal APIs, and references to classes the running JDK no longer has. Run it on the target JDK.
public final class UpgradeCheck {

    private final ToolProvider jdeps;

    public UpgradeCheck(ToolProvider jdeps) {
        this.jdeps = Objects.requireNonNull(jdeps);
    }

    public static UpgradeCheck withJdkTools() {
        return new UpgradeCheck(ToolProvider.findFirst("jdeps")
                .orElseThrow(() -> new IllegalStateException("jdeps not found: run on a full JDK")));
    }

    // One line per dependency on an internal API, such as "a.B -> sun.misc.Unsafe JDK internal API (...)".
    public List<String> internalApiUses(Path classes) {
        return dependencyLines("--jdk-internals", classes)
                .filter(line -> line.contains(" JDK internal API ("))
                .toList();
    }

    // One line per reference that neither the JDK nor the analyzed classes can satisfy.
    public List<String> missingClasses(Path classes) {
        return dependencyLines("--missing-deps", classes)
                .filter(line -> line.endsWith(" not found"))
                .toList();
    }

    // jdeps indents its per-class dependency lines; columns are padded with spaces, so they are collapsed.
    private Stream<String> dependencyLines(String option, Path classes) {
        StringWriter output = new StringWriter();
        PrintWriter writer = new PrintWriter(output, true);
        int exit = jdeps.run(writer, writer, option, classes.toString());
        if (exit != 0) {
            throw new IllegalStateException("jdeps " + option + " exited with " + exit + ": " + output);
        }
        return output.toString()
                .lines()
                .filter(line -> line.startsWith(" "))
                .map(line -> line.strip().replaceAll("\\s+", " "));
    }
}
```
<sub>Source: [labs/java-language/src/main/java/dev/interview/javalanguage/m07/s10/UpgradeCheck.java](../labs/java-language/src/main/java/dev/interview/javalanguage/m07/s10/UpgradeCheck.java)</sub>

In the lab on JDK 25, `internalApiUses` on a class that reads `sun.misc.Unsafe` returns exactly `legacy.OffHeap -> sun.misc.Unsafe JDK internal API (jdk.unsupported)`, `missingClasses` on the Java 8 JAXB class returns `legacy.HexCodec -> javax.xml.bind.DatatypeConverter not found`, and a class that uses `java.util.HexFormat` instead gets two empty lists [Lab: UpgradeCheckTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s10/UpgradeCheckTest.java). In a real build the argument is the directory of the application's classes and each JAR it ships (for a Spring Boot fat JAR, the contents of `BOOT-INF/lib/`), and `jdeprscan --for-removal` runs beside it as a process. There is no `#### Legacy` form; the JDK 25 man page still accepts the older spelling `-jdkinternals` used in many upgrade guides [Doc: jdeps man page, JDK 25](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jdeps.html).

### Failure modes and operations

- **`NoClassDefFoundError` or `ClassNotFoundException` for a `javax.*` class after 8 → 11.** A library or generated code still uses one of the Java EE APIs JEP 320 removed [Doc: JEP 320](https://openjdk.org/jeps/320). It fails on the first call, not at start-up, unless the class is touched during start-up [Lab: RemovedApisTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s10/RemovedApisTest.java). The incident below is this failure. What shows it: the missing class name in the error starts with `javax/xml/bind`, `javax/xml/ws`, `javax/activation`, `javax/annotation` or `javax/transaction`, or `org/omg` for CORBA; `jdeps --missing-deps` on the shipped JARs finds it ahead of time.
- **`InaccessibleObjectException` at start-up after 11 → 17.** An old library does deep reflection into JDK internals that JEP 403 closed. The diagnosis and the fix are [Q07.25](#q07-25); the mechanism, `opens` and `--add-opens`, is [§7](#7-the-module-system-jpms).
- **`NoSuchMethodError` or `UnsupportedOperationException` from a dependency.** A JAR compiled against an older JDK calls a method that was degraded (`Thread.stop`, since 20) or removed (`Thread.suspend`, since 23); it fails only when that path runs [Doc: JDK 23 release notes](https://www.oracle.com/java/technologies/javase/23-relnote-issues.html) [Lab: RemovedApisTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s10/RemovedApisTest.java). `jdeprscan --for-removal` on that JAR, run on the old JDK before the upgrade, lists such calls while they are still only deprecated.
- **The JVM does not start.** A retired option in a script, `JAVA_TOOL_OPTIONS` or a container's environment: removed `-XX` flags and the Security Manager options stop the JVM before `main` [Lab: LauncherRemovalsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s10/LauncherRemovalsTest.java). What shows it: a pod in `CrashLoopBackOff` with `Unrecognized VM option` or `Error occurred during initialization of VM` in its log and no application log line at all. Obsolete options only print a warning, which is the signal to remove them before they expire.
- **Behavior changes without an error.** The default charset ([Q06.22](06-java-exceptions-strings-io.md#q06-22)), locale data ([06 §10](06-java-exceptions-strings-io.md#10-internationalization-locale-resourcebundle-and-locale-sensitive-formatting)) and the default garbage collector and its tuning ([09 § 4](09-jvm-garbage-collection.md#4-hotspot-collectors-and-how-the-jvm-picks-one)) can change output or latency without any exception. Only tests that assert bytes and formats, and a canary compared with the old version on the same traffic, show them.
- **Tools and agents that read class files.** A Java 25 class file has major version 69 [Doc: JVMS 25 §4.1](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-4.html#jvms-4.1). A library that parses or generates bytecode (an APM agent, a mocking or proxy library, a code-coverage tool) has to know that version, so check each one's release notes for the JDK it supports and upgrade it before raising `--release`. A Java agent attached to a running JVM also triggers the JEP 451 warning since 21; agents loaded at start-up with `-javaagent` or `-agentlib` do not [Doc: JEP 451](https://openjdk.org/jeps/451).

Configuration: the build pins the target with `--release` (Maven's `maven.compiler.release`, [48](48-build-maven-and-gradle.md)), and the runtime image pins the JDK update; both change in separate commits. Observability: log `Runtime.version()` and the JVM's input arguments (`RuntimeMXBean.getInputArguments()`, which "returns the input arguments passed to the Java virtual machine" [Doc: Java 25 API, RuntimeMXBean](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/RuntimeMXBean.html)) once at start-up, so an incident can be matched to the JDK and options that ran it, and alert on the first `Picked up`, `Ignoring option` or `WARNING:` line from the JVM after a deployment. Deployment: change the runtime image first with the old bytecode target, run the canary, then raise `--release`; each step can be rolled back on its own ([01 §1](01-java-oop-fundamentals.md#1-how-java-runs)).

> [!IMPORTANT]
> **Production scenario: a SOAP client fails with `NoClassDefFoundError: javax/xml/bind/JAXBContext` after the move to Java 11.** *As the interviewer frames it:* "We upgraded an order service from Java 8 to Java 11 by changing the Docker base image. CI was green and the service started. An hour later, the first call to a partner's SOAP API failed with `NoClassDefFoundError: javax/xml/bind/JAXBContext`. Every other endpoint works. We rolled back. What happened, and how do we upgrade safely?"
> **Reasoning.** The build was never on Java 11: it still ran on the old JDK 8 agent, so the JAR contained calls to JAXB, which Java 8 shipped. JEP 320 removed the `java.xml.bind` module, with JAX-WS and the other Java EE modules, from the Java 11 runtime image, so the class does not exist at run time [Doc: JEP 320](https://openjdk.org/jeps/320). It failed an hour later, not at start-up, because a class is loaded when it is first used: the SOAP client's code path ran only on the first partner call, which the lab reproduces with a Java 8 class whose `DatatypeConverter` call throws `NoClassDefFoundError` only when invoked on JDK 25 [Lab: RemovedApisTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s10/RemovedApisTest.java). The fix is to ship JAXB as a library: JEP 320 lists the standalone API artifacts (`javax.xml.bind:jaxb-api`) and the reference implementation (`com.sun.xml.bind:jaxb-ri`) that keep the `javax.xml.bind` package [Doc: JEP 320](https://openjdk.org/jeps/320); a team that is also moving to Spring Boot 3 uses Jakarta XML Binding instead, whose 4.0 API JAR (`jakarta.xml.bind:jakarta.xml.bind-api:4.0.4`) holds `jakarta/xml/bind/JAXBContext.class` [Src: Maven Central, jakarta.xml.bind-api 4.0.4](https://repo1.maven.org/maven2/jakarta/xml/bind/jakarta.xml.bind-api/4.0.4/jakarta.xml.bind-api-4.0.4.jar), and regenerates the client code for that namespace. Prevention: build and test on the JDK you run, with `--release` set, so the next removal is a compile error (`compiler.err.doesnt.exist`) [Lab: RemovedApisTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s10/RemovedApisTest.java); run `jdeps --missing-deps` on every shipped JAR on the target JDK, which names this exact class before deployment [Lab: UpgradeCheckTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s10/UpgradeCheckTest.java); and have the canary exercise every outbound integration, not only the health check.

> [!NOTE]
> **Version notes.** Java 9: the module system; the Java EE modules deprecated for removal and not resolved by default for class-path code [Doc: JEP 320](https://openjdk.org/jeps/320); multi-release JARs [Final since Java 9, JEP 238](https://openjdk.org/jeps/238). Java 11: Java EE and CORBA modules `[Removed in Java 11]` [Doc: JEP 320](https://openjdk.org/jeps/320). Java 14: CMS `[Removed in Java 14]` [Doc: JEP 363](https://openjdk.org/jeps/363), Pack200 `[Removed in Java 14]` [Doc: JEP 367](https://openjdk.org/jeps/367). Java 15: Nashorn `[Removed in Java 15]` [Doc: JEP 372](https://openjdk.org/jeps/372). Java 17: `--illegal-access` obsolete [Doc: JEP 403](https://openjdk.org/jeps/403); RMI Activation `[Removed in Java 17]` [Doc: JEP 407](https://openjdk.org/jeps/407); Security Manager `[Deprecated for removal since Java 17 — use containers or OS sandboxing]` [Doc: JEP 411](https://openjdk.org/jeps/411). Java 18: UTF-8 by default [Doc: JEP 400](https://openjdk.org/jeps/400); finalization `[Deprecated for removal since Java 18 — use try-with-resources or java.lang.ref.Cleaner]` [Doc: JEP 421](https://openjdk.org/jeps/421). Java 20: `Thread.stop`, `suspend` and `resume` throw `UnsupportedOperationException` [Doc: JDK 20 release notes](https://www.oracle.com/java/technologies/javase/20-relnote-issues.html). Java 23: `Thread.suspend`/`resume` `[Removed in Java 23]` [Doc: JDK 23 release notes](https://www.oracle.com/java/technologies/javase/23-relnote-issues.html). Java 24: the Security Manager cannot be enabled [Doc: JEP 486](https://openjdk.org/jeps/486). Java 25 (default): 32-bit x86 port `[Removed in Java 25]` [Doc: JEP 503](https://openjdk.org/jeps/503). Java 26 (non-LTS, outside this guide's scope): Applet API `[Removed in Java 26]` [Doc: JEP 504](https://openjdk.org/jeps/504). Spring Boot 2.7: Java 8 baseline [Doc: Spring Boot 2.7.0, System Requirements](https://github.com/spring-projects/spring-boot/blob/v2.7.0/spring-boot-project/spring-boot-docs/src/docs/asciidoc/getting-started/system-requirements.adoc). Spring Boot 3.0: Java 17 and the Jakarta EE 9 namespace [Doc: Spring Boot 3.0.0, System Requirements](https://github.com/spring-projects/spring-boot/blob/v3.0.0/spring-boot-project/spring-boot-docs/src/docs/asciidoc/getting-started/system-requirements.adoc). Spring Boot 4.x (default): Java 17 to 27 [Doc: Spring Boot 4.1.2, System Requirements](https://github.com/spring-projects/spring-boot/blob/v4.1.2/documentation/spring-boot-docs/src/docs/antora/modules/ROOT/pages/system-requirements.adoc).

> [!NOTE]
> **Framework vs language.** The JDK decides which APIs, options and internals exist: JEP 320 removed the Java EE modules from Java SE, and the `javax` packages that belong to Java SE (`javax.sql`, `javax.crypto`) are still there in JDK 25 [Lab: RemovedApisTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s10/RemovedApisTest.java). Jakarta EE, a separate set of specifications, decided the `jakarta.*` namespace in its release 9 [Doc: Jakarta EE 9 Release Plan](https://github.com/jakartaee/platform/blob/gh-pages/jakartaee9/JakartaEE9ReleasePlan.md). Spring Boot decides which Java and which Jakarta EE versions a Boot generation supports: 3.0 adopted both Java 17 and Jakarta EE 9 in one release, which is why the two changes are often remembered as one [Doc: Spring Boot 3.0.0, System Requirements](https://github.com/spring-projects/spring-boot/blob/v3.0.0/spring-boot-project/spring-boot-docs/src/docs/asciidoc/getting-started/system-requirements.adoc). A JDK upgrade alone never changes an import; a Boot upgrade from 2 to 3 changes them on any JDK.

### Best practices and anti-patterns

- Build and test on the JDK you run, with `--release` set to the version you target, because only then does a removed API fail the compile instead of the first production call [Lab: RemovedApisTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s10/RemovedApisTest.java).
- Move the runtime first and the bytecode target second, in separate deployments, because a JDK image change with the old `--release` can be rolled back without rebuilding anything ([01 §1](01-java-oop-fundamentals.md#1-how-java-runs)).
- Run `jdeps --jdk-internals`, `jdeps --missing-deps` and `jdeprscan --for-removal` on the application and every dependency JAR as a build step of the upgrade branch, because they find failures in code you never compile [Lab: UpgradeCheckTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s10/UpgradeCheckTest.java).
- Treat removal warnings (`compiler.warn.has.been.deprecated.for.removal`) as errors in your own code, because the API behind them is next in line to throw or disappear, as `Thread.stop` and `Thread.suspend` did [Lab: RemovedApisTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s10/RemovedApisTest.java).
- Upgrade libraries before the JDK, starting with those that use internals or bytecode (agents, mocking, serialization, ORM), because they break first on a new JDK and the fix for it ships in their newer versions, and `jdeps` tells you which ones they are [Lab: UpgradeCheckTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s10/UpgradeCheckTest.java).
- Search every source of JVM options (start scripts, `JAVA_TOOL_OPTIONS`, `JDK_JAVA_OPTIONS`, Dockerfiles, Helm values) for retired options, and remove options that print `Ignoring option`, because an obsolete option becomes a start-up failure when it is finally removed [Lab: LauncherRemovalsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s10/LauncherRemovalsTest.java).
- Read the release notes of every feature release between the two LTS versions, not only the LTS ones, because removals land in the non-LTS releases too (CMS in 14, Nashorn in 15, `Thread.suspend` in 23) [Doc: JEP 363](https://openjdk.org/jeps/363) [Doc: JEP 372](https://openjdk.org/jeps/372) [Doc: JDK 23 release notes](https://www.oracle.com/java/technologies/javase/23-relnote-issues.html).
- In a library that must support several JDKs, use a multi-release JAR rather than reflection on version-specific APIs, because the JVM then picks the right class for its version and tools can still see every variant [Lab: MultiReleaseJarTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s10/MultiReleaseJarTest.java).
- **Security:** Do not rely on the Security Manager as an application sandbox, and plan its removal before moving to 24+, because it cannot be enabled any more [Lab: LauncherRemovalsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s10/LauncherRemovalsTest.java), and JEP 486 says applications "should be sandboxed in the same way as native applications, using technologies outside the JDK such as containers, hypervisors, and OS mechanisms" [Doc: JEP 486](https://openjdk.org/jeps/486).
- **Security:** Do not stay on an old LTS because the upgrade is hard, and do not answer an upgrade failure with a permanent `--add-opens`, because the first leaves the runtime outside its vendor's support window ([VERSIONS](../VERSIONS.md) lists the support dates) and the second removes a protection for every class in the JVM ([§7](#7-the-module-system-jpms)).

### Misconceptions and traps

- *"`javax` → `jakarta` is a Java 17 change."* The JDK removed the Java EE modules in 11 and renamed nothing; the `jakarta.*` namespace comes from Jakarta EE 9 and arrived in Spring applications with Spring Boot 3.0, which also required Java 17 [Doc: JEP 320](https://openjdk.org/jeps/320) [Doc: Jakarta EE 9 Release Plan](https://github.com/jakartaee/platform/blob/gh-pages/jakartaee9/JakartaEE9ReleasePlan.md) [Doc: Spring Boot 3.0.0, System Requirements](https://github.com/spring-projects/spring-boot/blob/v3.0.0/spring-boot-project/spring-boot-docs/src/docs/asciidoc/getting-started/system-requirements.adoc). The myth comes from doing both upgrades in one project.
- *"Every `javax` package moved to `jakarta`."* Only Java EE (now Jakarta EE) APIs moved; Java SE's `javax.sql`, `javax.crypto` and others are still in the JDK [Lab: RemovedApisTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s10/RemovedApisTest.java). Search-and-replace migration scripts that rewrote all of `javax.` are where it shows.
- *"Skipping LTS versions is unsafe."* Going from 8 to 21 directly is a question of test scope, not a rule: removals are cumulative, so the target JDK's compiler and `jdeps` see all of them at once [Lab: UpgradeCheckTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s10/UpgradeCheckTest.java). What the jump costs is diagnosis: when several changes break at once, an intermediate LTS step isolates them. The myth comes from the 8 → 9 era, when the module system broke many tools at the same time.
- *"If it compiles on the new JDK, it runs."* Compiling checks only your source, and only against the `--release` you give; dependencies, launcher options, reflection and changed defaults are checked at start-up or on the first call [Lab: LauncherRemovalsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s10/LauncherRemovalsTest.java) [Lab: RemovedApisTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s10/RemovedApisTest.java). It sounds right because in the class-path years a green build on JDK 8 usually meant a working JAR on JDK 8.
- *"A deprecated API keeps working until it is removed."* `Thread.stop` is still present in JDK 25 and throws `UnsupportedOperationException` on every call [Src: JDK 25, Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java) [Lab: RemovedApisTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s10/RemovedApisTest.java). Once true for `Thread.stop`: until Java 19 it still stopped the thread. Now: an API can be degraded before it is removed [Changed in Java 20: Thread.stop throws UnsupportedOperationException] [Doc: JDK 20 release notes](https://www.oracle.com/java/technologies/javase/20-relnote-issues.html). The myth comes from the decades in which deprecation changed nothing at run time: `Thread.stop` was deprecated in Java 1.2 and kept working until Java 19 [Doc: JDK 18 release notes](https://www.oracle.com/java/technologies/javase/18-relnote-issues.html).
- *"A warning about an option is harmless."* An obsolete option is ignored with a warning only until it is removed; then the same command line stops the JVM [Doc: java man page, JDK 25](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html) [Lab: LauncherRemovalsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s10/LauncherRemovalsTest.java). The warning prints once at start-up, where nobody reads it.

Questions that drill this section: [Q07.25](#q07-25) for the strong-encapsulation start-up incident after 11 → 17, and [Q07.26](#q07-26) for planning a Java 8 Spring Boot 2 service's upgrade to Java 25.

## Summary
Since JDK 10 a feature release ships every six months, and a feature boards the first release in which it is ready; LTS is a vendor's promise to maintain some releases (8, 11, 17, 21, 25) for years, not a different kind of build, and the releases in between are not betas. A preview feature is fully specified and implemented but impermanent: it is off unless both `javac` and `java` get `--enable-preview`, which turns on every preview feature of that release at once, and a class that uses one is marked with minor version 65535 and runs only on the release that compiled it, so the next JDK refuses it even with the flag. An LTS does not make its previews stable: string templates were previewed in 21 and 22 and removed in 23. Incubator APIs live in `jdk.incubator.*` modules added with `--add-modules`, and experimental features are HotSpot options unlocked with `-XX:+UnlockExperimentalVMOptions` ([§1](#1-the-release-model-cadence-lts-and-preview-features)). `var` asks the compiler to write in the initializer's static type, once, at compile time, so nothing becomes dynamic; it works for local variables with an initializer and, since Java 11, lambda parameters, and it is a contextual keyword, so `var var = 1;` compiles. Colon labels fall through until `break` or `yield` in a statement and an expression alike, while arrow labels never do. A switch expression must be exhaustive, so naming every enum constant is enough and a `default` only throws away the compile error you would get when a constant is added; an arrow-form statement over an enum is not checked at all; and an exhaustive switch can still fail at run time with `MatchException` when the enum is recompiled with a new constant ([§2](#2-var-and-switch-expressions)). A sealed type lists its permitted direct subtypes, and each of them must say how the hierarchy continues: `final`, `sealed` or `non-sealed`, which records and enums do implicitly. `permits` may be left out only when every subtype is in the same file; otherwise they live in the same package on the class path, or anywhere in the same named module. `javac` checks the list, and so does the JVM for every class it defines, which is why a stale binary or a CGLIB proxy subclass of a sealed class fails; `non-sealed` reopens only its own branch, so a `switch` with one case per permitted subtype stays exhaustive ([§3](#3-sealed-classes-and-interfaces)).

A pattern binds names only where the match is certain: in the `then` branch, not the `else` branch, and on the right of `||` only when the left side was a negated `instanceof`. `null` never matches a top-level pattern, so a pattern `instanceof` needs no null check. A record pattern calls the accessor of every component, `_` included, left to right, and an accessor that throws turns the match into a `MatchException`; a nested record pattern never matches `null`, but a nested type pattern that covers the component's whole type does. Since Java 22, `_` declares an unnamed variable or pattern that cannot be read ([§4](#4-pattern-matching-instanceof-record-patterns-and-unnamed-patterns)). In a pattern `switch` the first label that applies wins and a guard that is `false` moves the search to the next label in source order, so label order is semantics; a label that an earlier one dominates and a `switch` that misses a kind are compile errors, and exhaustiveness is judged from the unguarded labels only. `default` never matches `null`: a `switch` without `case null` throws `NullPointerException` before any label is tried. The compiled code is one `invokedynamic` call site bootstrapped by `SwitchBootstraps.typeSwitch`, called again after a failed guard, plus a synthetic default that throws `MatchException` for a subtype or constant added after compilation, which is why a new permitted subtype in a library is a breaking change for every caller that switches over the type ([§5](#5-pattern-matching-for-switch-guards-dominance-null-and-exhaustiveness)). `import module java.base;` imports, on demand, every public top-level type of every package the module exports, plus the exports of the modules it `requires transitive`. It ranks below both other forms: a single-type import shadows everything and a package on-demand import shadows a module import, so a clash is an error only where the name is used, and can stay hidden until someone types it. The class file is identical to one written with single-type imports, and class-path code can use module imports too ([§6](#6-java-25-language-additions-module-import-declarations)).

A module reads only what it `requires`; `requires transitive` passes that readability on to its own readers; `exports` makes a package's public types and their public and protected members accessible, checked by `javac` and again by the JVM; and `opens` grants deep reflection at run time only. Every package that is neither exported nor opened is strongly encapsulated, so `setAccessible` on a private field of an exported package throws `InaccessibleObjectException`. Class-path code lands in the unnamed module, where the first JAR that contains a class wins silently; the module path checks the graph at start-up and refuses a split package. Since Java 17 `--illegal-access` is ignored, and `--add-opens` removes one package's protection for every caller in that runtime ([§7](#7-the-module-system-jpms)). `HttpClient` is one immutable client per application, configured with its connect timeout, redirect policy, preferred version and executor, and every `HttpRequest` carries its own `timeout`. By default it follows no redirects and has no timeout of either kind; `connectTimeout` covers only opening a new connection, so a partner that accepts and never answers holds a `send` forever; a 404 or 500 is a response, not an exception; `sendAsync` returns a `CompletableFuture` without blocking a thread per request; and HTTP/2 is attempted with a fallback to HTTP/1.1. Among the library additions, `Math.absExact` (Java 15) throws where `Math.abs(Integer.MIN_VALUE)` returns a negative number ([§8](#8-httpclient-and-the-library-changes-worth-knowing)). A `java.time` type states how much you know about a moment: a `LocalDateTime` is a wall-clock reading, not an instant; a `ZonedDateTime` carries the zone's rules; an `Instant` is a point on the UTC timeline; `Duration` counts seconds and `Period` calendar units, so across a DST gap they give different results; and "now" comes from an injected `Clock`. A `java.util.Date` is only milliseconds since the epoch, whatever its `toString` prints; in a `DateTimeFormatter` pattern `yyyy` is the year-of-era, `uuuu` is the year, and an `ofPattern` formatter is `SMART`, which turns February 30 into February 28 ([§9](#9-date-and-time-from-date-and-calendar-to-javatime)). An upgrade passes three gates: the compiler, which checks only your source against the `--release` you give; the launcher, which rejects options that were removed; and run time, which finds removed APIs in libraries, closed JDK internals and changed defaults only on the paths that run. `jdeps` and `jdeprscan` move those findings to build time, the runtime moves first while `--release` stays old, and `javax` → `jakarta` comes from Jakarta EE 9 with Spring Boot 3.0, not from any JDK. A deprecated API can be degraded before it is removed: `Thread.stop` throws `UnsupportedOperationException` since Java 20 ([§10](#10-migration-paths-from-java-8-to-25)).

## Question bank

<a id="q07-01"></a>
### Q07.01 · Concept · The Java release model: six-month feature releases, LTS, and what preview, incubator and experimental mean

A team on Java 17 plans its next upgrade. One engineer says: "We only ever move to LTS releases, because the releases in between are betas without the important features. Once we are on 21 we can also use its preview features, string templates for example, because 21 is an LTS and LTS means stable." Explain how Java releases work, what LTS, preview, incubator and experimental mean, and which parts of the engineer's statement are wrong.

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Since JDK 10, OpenJDK ships a feature release every six months, in March and September, whether or not a given feature is ready; a feature boards the first release in which it is done. Every feature release goes through the same process. LTS (long-term support) is a promise a vendor makes to maintain some releases for years: Oracle names 8, 11, 17, 21 and 25, and plans 29 for September 2027. It is not a different kind of build, and the releases in between are not betas. A **preview** feature is a language or JVM feature that is fully specified and implemented but may still change or disappear; it is off unless both `javac` and `java` get `--enable-preview`, and its class files run only on the release that compiled them. An **incubator** module is a non-final API in a `jdk.incubator.*` module that must be added with `--add-modules`. An **experimental** feature is a HotSpot option that must be unlocked with `-XX:+UnlockExperimentalVMOptions`. The engineer is wrong twice: non-LTS releases are full releases, and an LTS does not make its preview features stable. String templates, a preview in 21 and 22, were removed in 23.

**Full explanation.** [§1](#1-the-release-model-cadence-lts-and-preview-features) has the mechanism; here is what the engineer got wrong.
- *"The releases in between are betas."* JEP 3 gives every feature release the same schedule: a fork from the main line three months before release, then rampdown phases [Doc: JEP 3](https://openjdk.org/jeps/3). Update releases follow one month after each feature release and then every three months, and are expected "never to include incompatible changes" [Doc: JEP 322](https://openjdk.org/jeps/322). What a non-LTS release lacks is a long support window: Oracle treats it as superseded as soon as the next feature release ships [Doc: Oracle Java SE Support Roadmap](https://www.oracle.com/java/technologies/java-se-support-roadmap.html). Staying on non-LTS releases is a valid choice for a team that can upgrade every six months.
- *"Without the important features."* Features land in whichever release they are ready for. Records were final in 16 and switch expressions in 14, both non-LTS releases; a team that moves from LTS to LTS meets them together in 17, which is why they look like a "Java 17 package" ([§1](#1-the-release-model-cadence-lts-and-preview-features) has the map by LTS step).
- *"LTS means stable, so its preview features are safe."* LTS covers the release's final features. A preview feature is "fully specified, fully implemented, and yet impermanent" [Doc: JEP 12](https://openjdk.org/jeps/12), and its status does not change because the release is an LTS. String templates were previewed in JDK 21 and 22 and then withdrawn: "we withdrew this feature and removed it from JDK 23" [Doc: JEP 430](https://openjdk.org/jeps/430) [Doc: JEP 465](https://openjdk.org/jeps/465). Code that used them had to be rewritten, and its class files were pinned to the release that compiled them ([Q07.02](#q07-02), [Q07.03](#q07-03)).

The three kinds of "not final yet" differ in what they are, where they live, and how you turn them on:

| | Preview | Incubator | Experimental |
|---|---|---|---|
| What | a Java SE language or JVM feature, at least "95% done" [Doc: JEP 12](https://openjdk.org/jeps/12) | a non-final API, not part of Java SE [Doc: JEP 11](https://openjdk.org/jeps/11) | a HotSpot (JVM implementation) feature, possibly far from done [Doc: JEP 12](https://openjdk.org/jeps/12) |
| Where | in the language and the JVM, with its final syntax | a `jdk.incubator.*` module | a `-XX` option |
| How to turn it on | `--enable-preview` on `javac` (with `--release` or `-source` of that JDK) and on `java`, all preview features at once | `--add-modules jdk.incubator.<name>`; the module is not resolved by default [Lab: ReleaseModelTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s01/ReleaseModelTest.java) | `-XX:+UnlockExperimentalVMOptions` plus the feature's option; JEP 12's example is ZGC in JDK 11 [Doc: JEP 12](https://openjdk.org/jeps/12) |
| What you risk | rewriting the code, and class files that load only on one release | API changes in every release (the Vector API was in its tenth incubator round in JDK 25 [Doc: JEP 508](https://openjdk.org/jeps/508)) | instability; the option can change or go away |

**Follow-ups an interviewer will ask.**
- *How does code find out which release it runs on?* With `Runtime.version().feature()`, which returns 25 on JDK 25 [Lab: ReleaseModelTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s01/ReleaseModelTest.java). Parsing the `java.version` string breaks, because its format changed in 9 (JEP 223 dropped the `1.` prefix) and again in 10 (JEP 322) [Doc: JEP 223](https://openjdk.org/jeps/223) [Doc: JEP 322](https://openjdk.org/jeps/322).
- *Can you turn on only the one preview feature you want?* No. An implementation "must not allow preview features to be enabled on an individual basis" [Doc: JEP 12](https://openjdk.org/jeps/12), so `--enable-preview` turns them all on.
- *Who decides how long a release is supported?* The vendor that builds and ships it, not OpenJDK. JEP 322 only lets an implementor add an `LTS` suffix to the version string [Doc: JEP 322](https://openjdk.org/jeps/322); Oracle's dates are on its roadmap, which marks the next LTS date "subject to change" [Doc: Oracle Java SE Support Roadmap](https://www.oracle.com/java/technologies/java-se-support-roadmap.html), and other vendors' dates are in [VERSIONS.md "Support policies"](../VERSIONS.md#support-policies).

**Trap to avoid.** Calling LTS releases "the stable ones" and the others "betas". Every feature release is a production release built the same way; LTS is a support contract a vendor offers for some of them.

</details>

<a id="q07-02"></a>
### Q07.02 · Output · A preview feature with and without `--enable-preview`: what does `javac` report, what does the class file record, and what does `java` say?

`Main.java` uses primitive type patterns [Preview in Java 25, JEP 507], a preview feature of JDK 25 used here only as a specimen [Doc: JEP 507](https://openjdk.org/jeps/507):

```java
// Excerpt of labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java
    // Q07.02: primitive type patterns are a preview feature in Java 25 (JEP 507), used only as a specimen.
    private static final String PREVIEW_MAIN = """
            public class Main {
                static String size(int value) {
                    return switch (value) {
                        case byte b -> "byte " + b;
                        case int i -> "int " + i;
                    };
                }

                public static void main(String[] args) {
                    System.out.println(size(100) + ", " + size(300));
                }
            }
            """;
```

On JDK 25, in an empty directory, what does each command print?

```bash
javac --release 25 Main.java                    # 1
javac --release 25 --enable-preview Main.java   # 2
javap -v Main.class | grep -E 'minor|major'     # 3
java -cp . Main                                 # 4
java --enable-preview -cp . Main                # 5
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).**

```text
# 1
Main.java:4: error: primitive patterns are a preview feature and are disabled by default.
            case byte b -> "byte " + b;
                 ^
  (use --enable-preview to enable primitive patterns)
1 error
# 2
Note: Main.java uses preview features of Java SE 25.
Note: Recompile with -Xlint:preview for details.
# 3
  minor version: 65535
  major version: 69
# 4
Error: LinkageError occurred while loading main class Main
	java.lang.UnsupportedClassVersionError: Preview features are not enabled for Main (class file version 69.65535). Try running with '--enable-preview'
# 5
byte 100, int 300
```

Preview features are off by default, so command 1 fails and writes no class file. With the flag, `javac` compiles and always prints the two notes. The class file records the dependency as minor version 65535, and the JVM refuses to load such a class unless it was started with `--enable-preview` too.

**Full explanation.** Each line comes from one rule of [§1](#1-the-release-model-cadence-lts-and-preview-features). Command 1: all preview features are disabled unless enabled, and the diagnostic key is `compiler.err.preview.feature.disabled.plural`. Command 2: `--enable-preview` is accepted only with `--release 25` or `-source 25` on JDK 25, and the notes cannot be turned off, because "developers must be unfailingly aware of their reliance" on a preview feature [Doc: JEP 12](https://openjdk.org/jeps/12) [Doc: javac 25 man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/javac.html). Command 3: "a class file with version number 69.65535 depends on the preview features of Java SE 25" [Doc: JVMS 25 §4.1](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-4.html#jvms-4.1); 69 is the class file major version of Java 25. Commands 4 and 5: the JVM checks the minor version when it defines the class, and the launcher reports the `UnsupportedClassVersionError` as a `LinkageError` while loading the main class, with exit status 1 [Doc: java 25 man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html). With the flag, `size(100)` matches `case byte b`, because 100 fits in a byte without loss, and `size(300)` falls to `case int i`. The lab compiles the same source in memory and launches the class in a child JVM with and without the flag. It asserts the diagnostic, the notes, the version 69.65535 and the launcher's lines [Lab: Q07OutputsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java). The `javap` lines are the same two numbers in `javap`'s format.

**Follow-ups an interviewer will ask.**
- *What does `javac --enable-preview Main.java` (without `--release`) say?* It refuses the flag on its own (`compiler.err.preview.without.source.or.release`), and `--release 24 --enable-preview` fails with "preview language features are only supported for release 25" (`compiler.err.preview.not.latest`) [Lab: ReleaseModelTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s01/ReleaseModelTest.java).
- *How do you list which classes use preview features at run time?* Start the JVM with `-Xlog:class+preview`. In the lab, command 5 with that option also prints `Loading class Main that depends on preview features (class file version 69.65535)` [Doc: JEP 12](https://openjdk.org/jeps/12) [Lab: Q07OutputsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java). It lists only classes that load, so a build step that reads the class files (§1's `PreviewClassScan`) is the complete check.
- *Is every class compiled with `--enable-preview` marked 65535?* No, only those that use a preview feature; a class with only final features keeps 69.0 [Lab: ReleaseModelTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s01/ReleaseModelTest.java).

**Trap to avoid.** Answering that command 4 prints the output with a warning. The JVM does not run the class at all: preview is enforced at class definition, not by a warning.

</details>

<a id="q07-03"></a>
### Q07.03 · Production scenario · After a JDK upgrade, a service built with `--enable-preview` no longer starts

*As the interviewer frames it:* "An order service was built on JDK 21 in 2024. The team added `--enable-preview` to the compiler arguments and to the start-up options, to use unnamed variables (`_`) in loops and string templates in log messages. Today the platform team moved the base image to JDK 25, the new LTS. The service no longer starts: every pod crash-loops, and the log shows a `LinkageError` while loading the main class, `UnsupportedClassVersionError: … (class file version 65.65535) was compiled with preview features that are unsupported`. The start-up options still contain `--enable-preview`. What happened, how do you confirm it, and how do you fix and prevent it?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** The application's classes were compiled by JDK 21 with preview features, so they carry version 65.65535, and a JVM loads a preview class only on the release that compiled it, whatever its options. JDK 25 refuses them even with `--enable-preview`. Confirm it from the version in the message and with `javap -v` or a class-file scan of the JAR and its dependencies. To restore service, roll the image back to JDK 21. The real fix is to remove `--enable-preview`, recompile with `--release 25`, and rewrite what no longer compiles. The unnamed variables compile unchanged, because they are final since Java 22, but the string templates must be rewritten, because they were removed. To prevent a repeat, make the build fail on any class with minor version 65535, never pass `--enable-preview` in production builds, and build and test against the next JDK before the base image changes.

**Full explanation.**
- **What the symptoms tell you.** All pods fail the same way at start-up, right after the image change and with no code change, so the cause is the class files meeting a new runtime, not data or load. The message has two parts: 65 is the class file major version of Java 21, and 65535 is the preview marker ([Q07.02](#q07-02)).
- **Hypotheses, ranked.**
  1. *The application was compiled with JDK 21 preview features.* JVMS §4.1: a class file with version M.65535 for an M older than the running release "may not be loaded, regardless of whether preview features are enabled" [Doc: JVMS 25 §4.1](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-4.html#jvms-4.1). This fits every symptom, including the fact that `--enable-preview` in the start-up options does not help.
  2. *A dependency was compiled with preview features.* An internal library built by another team with the same flag fails the same way, as soon as one of its classes loads. The class named in the message tells you which JAR it comes from.
  3. *A plain version mismatch.* A runtime older than the compiler fails with a different message, "compiled by a more recent version of the Java Runtime", and with a minor version of 0 ([01 §1](01-java-oop-fundamentals.md#1-how-java-runs)). The 65535 in this message rules it out, but it is the usual first guess, and the wrong fix for it (lowering `--release`) changes nothing here.
- **The evidence that confirms one.** Run `javap -v` on the class named in the error: `minor version: 65535`, `major version: 65`. Then list every affected class in the application JAR and in each dependency JAR with a class-file scan such as §1's `PreviewClassScan`, which reads the version instead of trusting build flags [Lab: PreviewClassScanTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s01/PreviewClassScanTest.java). Check the build for `--enable-preview` in the compiler arguments and in `JAVA_TOOL_OPTIONS` or `JDK_JAVA_OPTIONS` in the image. On the old JDK 21 image, `-Xlog:class+preview` lists each preview class as it loads [Doc: JEP 12](https://openjdk.org/jeps/12). The lab reproduces the failure: a preview class with its header set to 65.65535 is refused by JDK 25 with the message above, with and without `--enable-preview` [Lab: Q07OutputsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java).
- **The fix.** First restore service: the classes run on JDK 21 with `--enable-preview`, so roll the base image back. Then remove the dependency on preview features. Delete `--enable-preview` from the build and the start-up options and compile with `--release 25`. Unnamed variables were a preview in 21 (JEP 443) and are final since 22 (JEP 456) [Doc: JEP 443](https://openjdk.org/jeps/443) [Doc: JEP 456](https://openjdk.org/jeps/456), so that code compiles unchanged on 25 without any flag, and its class file has minor version 0. On `--release 21` the same loop fails with `compiler.err.feature.not.supported.in.source.plural`, which is why the team needed the flag in the first place [Lab: Q07OutputsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java). String templates no longer exist: `STR."Hello \{name}"` fails on JDK 25 with `illegal escape character` (`compiler.err.illegal.esc.char`), with or without `--enable-preview` [Doc: JEP 465](https://openjdk.org/jeps/465) [Lab: Q07OutputsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java). Rewrite those lines with concatenation or `String.formatted`. Rebuild the dependencies the scan found in the same way, then roll the JDK 25 image forward again.
- **Prevention and what to monitor.** Fail the build when any class in the artifact or its dependencies has minor version 65535 ([§1](#1-the-release-model-cadence-lts-and-preview-features) Best practices). Keep `--enable-preview` out of production build profiles and launch scripts, and try preview features only in a separate module or branch. Run CI against the next target JDK before the platform team switches the base image, so the failure shows up as a red build and not as a crash loop. On the operations side, alert on a deployment whose pods restart at start-up, and roll it back automatically. [§10](#10-migration-paths-from-java-8-to-25) covers the other ways a JDK upgrade fails at start-up.

**Follow-ups an interviewer will ask.**
- *Why does the JVM refuse an old preview class at all, when it runs Java 8 classes happily?* Because the preview feature may have changed or gone: the rule "prevents such class files from running years into the future, long after the preview features that were enjoyed by the developer have been removed or finalized in a different form" [Doc: JEP 12](https://openjdk.org/jeps/12). Old class files without the marker keep running.
- *Could the team have stayed on JDK 22 or 23 instead?* Not with these class files. A 65.65535 class runs only on JDK 21, so every upgrade, even to a non-LTS release, needs a rebuild. On 23 the string templates would not compile either.
- *The fix for unnamed variables was just a rebuild. Why not keep `--enable-preview` for the next feature?* Because each release repeats the problem: the next base-image change crash-loops again, and if a feature is withdrawn, as string templates were, the rebuild becomes a rewrite.

**Trap to avoid.** Treating it as an ordinary "compiled by a more recent version" error and changing `--release` or the image tag until it starts. Only rebuilding without preview features on the target JDK fixes it; on any JDK other than 21, `--enable-preview` does not help.

</details>

<a id="q07-04"></a>
### Q07.04 · Concept · `var`: what it infers, where it is not allowed, and when it hurts readability
<!-- ledger: honeywell-optum-md-01-11 -->

A candidate explains `var`: "It is like JavaScript's `var`: the variable takes whatever you assign to it, and the type is worked out at run time. You can use it anywhere a type goes, including fields, to save typing. `var x = null;` gives you an `Object`. And since `var` is a keyword now, you can no longer call a variable `var`." Correct each claim, then say what `var` infers, where it is rejected, and when it makes code harder to read.

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** `var` is local variable type inference: the compiler takes the static type of the initializer and writes it in for you, once, at compile time. The variable keeps that type, and the class file is identical to the one with the type written out. It works only for local variables that have an initializer (including `for` loops, enhanced `for` loops and try-with-resources) and, since Java 11, for lambda parameters. It is rejected for fields, method parameters, return types and `catch` parameters, and when there is nothing usable to infer from: no initializer, `null`, an array initializer, a lambda or a method reference. `var` is a contextual keyword, so `var var = 1;` still compiles. It hurts readability when the initializer does not show the type (`var result = service.process(input)`), with literals that should not be `int` or `double`, and with the diamond, where it infers `Object` type arguments. All four of the candidate's claims are wrong.

**Full explanation.** The rules and their `javac` keys are in [§2](#2-var-and-switch-expressions). Here is each claim corrected:
- *"The type is worked out at run time and follows what you assign."* The variable gets the type of its initializer, computed by `javac`, and a later assignment of another type is a compile error [Doc: JEP 286](https://openjdk.org/jeps/286) [Doc: JLS 25 §14.4.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.4.1). Nothing is left for run time: in the lab, a method that uses `var items = new ArrayList<String>()` and the same method with `ArrayList<String>` written out compile to byte-identical class files, with or without debug information (`-g`) [Lab: Q07OutputsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java).
- *"Anywhere a type goes, including fields."* JEP 286 excludes "method formals, constructor formals, method return types, fields, catch formals, or any other kind of variable declaration" [Doc: JEP 286](https://openjdk.org/jeps/286). These types are part of a contract that other code compiles against, so they must be written out. `javac` reports `compiler.err.restricted.type.not.allowed.here` [Lab: VarRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s02/VarRulesTest.java).
- *"`var x = null;` gives an `Object`."* It does not compile: the null type is not a usable variable type, and `javac` reports `compiler.err.cant.infer.local.var.type`, the same key as for a missing initializer, an array initializer, a lambda or a method reference [Doc: JLS 25 §14.4.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.4.1) [Lab: VarRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s02/VarRulesTest.java).
- *"`var` is a keyword, so no variable can be called `var`."* It is a contextual keyword. It means "infer the type" only where a local variable type is expected, so `var var = 1;` compiles. Only a *type* named `var` is rejected [Doc: JLS 25 §3.9](https://docs.oracle.com/javase/specs/jls/se25/html/jls-3.html#jls-3.9) [Lab: VarRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s02/VarRulesTest.java). This kept existing code that used `var` as a name compiling.

**What it infers.** The compiler types the initializer as a standalone expression, without a target type, and uses the upward projection of that type, a supertype with no capture variables [Doc: JLS 25 §14.4.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.4.1). This has three effects:
- the concrete class, not an interface: `var list = new ArrayList<String>()` is an `ArrayList<String>`;
- `int` for an integer literal and `double` for a decimal one, so `var flags = 0;` cannot later be assigned to a `byte`;
- types you cannot write: in the lab, a `var` holding an anonymous class can use that class's extra fields [Lab: VarRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s02/VarRulesTest.java).

**When it hurts readability.** The OpenJDK style guidelines start from "reading code is more important than writing code" and "code should be clear from local reasoning" [Doc: LVTI style guidelines](https://openjdk.org/projects/amber/guides/lvti-style-guide). By those rules:
- `var` fits when the initializer names the type (`var orders = new ArrayList<Order>()`) or when it breaks up a long chained expression;
- it hurts when the type matters and the right-hand side hides it (`var result = service.process(input)`) and when the variable's scope is long;
- it needs care with literals and with the diamond or generic methods, the style guide's G6 and G7.

Use descriptive names, since the name now carries what the type used to [Doc: LVTI style guidelines](https://openjdk.org/projects/amber/guides/lvti-style-guide).

**Follow-ups an interviewer will ask.**
- *Why allow `var` on lambda parameters, when `(x, y) -> x + y` already infers them?* So that the parameters can carry annotations without writing out their types: `(@NonNull var x, @NonNull var y) -> x + y`. A lambda must use `var` for all of its parameters or none (`compiler.err.invalid.lambda.parameter.declaration`) [Doc: JEP 323](https://openjdk.org/jeps/323) [Lab: VarRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s02/VarRulesTest.java).
- *What is `var list = new ArrayList<>();`?* An `ArrayList<Object>`, because without a target type the diamond infers its broadest type; [Q03.05](03-java-generics.md#q03-05) drills it.
- *Why doesn't `var f = x -> x` compile?* A lambda has no type of its own and needs a target type, which `var` does not provide; [Q05.02](05-java-lambdas-streams-optional.md#q05-02) explains target typing.

**Trap to avoid.** Saying `var` "makes Java dynamically typed" or "infers the most general type". It fixes one static type at compile time, and that type is the initializer's exact type, often more specific than the declaration you would have written.

</details>

<a id="q07-05"></a>
### Q07.05 · Output · `switch` statement vs `switch` expression: fall-through, arrow labels, `yield`, and an enum switch without `default`
<!-- ledger: core-java-240-06-22, core-java-pdf-02-57, core-java-pdf-03-72 -->

What does this print? Then: if `case HIGH` is deleted from `weight`, what does `javac` say, and why does `arrowStatement`, which has no `case HIGH` at all, compile?

```java
// Excerpt of labs/java-language/src/main/java/dev/interview/javalanguage/m07/outputs/Q07_05.java
    enum Level {
        LOW,
        MEDIUM,
        HIGH
    }

    static String statement(int code) {
        StringBuilder out = new StringBuilder();
        switch (code) {
            case 1:
                out.append("one ");
            case 2:
                out.append("two ");
                break;
            case 3:
                out.append("three ");
            default:
                out.append("other ");
        }
        return out.toString().trim();
    }

    static String arrow(int code) {
        return switch (code) {
            case 1, 2 -> "small";
            case 3 -> {
                String word = "th" + "ree";
                yield word.toUpperCase();
            }
            default -> "other";
        };
    }

    static String colonExpression(int code) {
        return switch (code) {
            case 1:
                System.out.print("[one] ");
            case 2:
                yield "low";
            default:
                yield "high";
        };
    }

    static int weight(Level level) {
        return switch (level) {
            case LOW -> 1;
            case MEDIUM -> 5;
            case HIGH -> 10;
        };
    }

    static int arrowStatement(Level level) {
        int score = -1;
        switch (level) {
            case LOW -> score = 1;
            case MEDIUM -> score = 5;
        }
        return score;
    }

    public static void main(String[] args) {
        System.out.println(statement(1));
        System.out.println(statement(3));
        System.out.println(statement(7));
        System.out.println(arrow(2) + " " + arrow(3) + " " + arrow(9));
        System.out.println(colonExpression(1));
        System.out.println(colonExpression(5));
        System.out.println(weight(Level.HIGH) + weight(Level.LOW));
        System.out.println(arrowStatement(Level.HIGH));
    }
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).**

```text
one two
three other
other
small THREE other
[one] low
high
11
-1
```

Colon labels fall through until a `break` or `yield`, in a statement and in an expression alike. So `statement(1)` runs the `case 2` code too, `statement(3)` runs into `default`, and `colonExpression(1)` prints `[one] ` and then falls into `yield "low"`. Arrow labels never fall through, and one label can list several constants. `weight` names every constant, so it needs no `default`. Deleting `case HIGH` from it is a compile error, `compiler.err.not.exhaustive`. The arrow-form *statement* is not checked for exhaustiveness, so `arrowStatement` compiles without `case HIGH`, and `arrowStatement(HIGH)` silently keeps its initial value, -1.

**Full explanation.** Two choices are independent: the label form (colon, which falls through, or arrow, which does not) and statement or expression [Doc: JEP 361](https://openjdk.org/jeps/361). Each method shows one combination:
- `statement` is the classic colon-form statement. Execution starts at the matching label and runs on through the labels below it until `break` [Doc: JLS 25 §14.11.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.11.3). For 7 only `default` matches.
- `arrow` is an arrow-form expression. A label may list `1, 2`, and a block produces its value with `yield`.
- `colonExpression` is a colon-form expression. It falls through exactly like the statement does, and `yield` both ends it and gives its value [Doc: JLS 25 §15.28](https://docs.oracle.com/javase/specs/jls/se25/html/jls-15.html#jls-15.28).
- `weight` is exhaustive because it names every constant of `Level`, so "a `default` label is permitted, but not required" [Doc: JLS 25 §14.11.1.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.11.1.1).
- `arrowStatement` is a `switch` statement over an enum with no pattern and no `case null` label. That is not an *enhanced* statement, and only enhanced statements must be exhaustive [Doc: JLS 25 §14.11.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.11.2).

The lab runs `main` and asserts the eight lines, and it compiles `weight` without `case HIGH` and asserts `compiler.err.not.exhaustive` [Lab: Q07OutputsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java). [§2](#2-var-and-switch-expressions) has the evaluation rules and what happens when an enum gains a constant after the switch was compiled.

**Follow-ups an interviewer will ask.**
- *Which types can a `switch` select on?* In Java 17 the selector had to be `char`, `byte`, `short`, `int`, their wrappers `Character`, `Byte`, `Short`, `Integer`, `String` or an enum [Doc: JLS 17 §14.11](https://docs.oracle.com/javase/specs/jls/se17/html/jls-14.html#jls-14.11). Since Java 21 it may be `char`, `byte`, `short`, `int` "or a reference type", and patterns make any reference type useful [Doc: JLS 25 §14.11](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.11) ([§5](#5-pattern-matching-for-switch-guards-dominance-null-and-exhaustiveness)). `long`, `float`, `double` and `boolean` are still rejected. In the lab, `javac` 25 rejects a `long` selector with the message that primitive patterns are a preview feature, because that preview (JEP 507) is what would allow it [Doc: JEP 507](https://openjdk.org/jeps/507) [Lab: Q07OutputsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java). What a `case` constant may be and what a `null` selector does are [Q01.09](01-java-oop-fundamentals.md#q01-09).
- *When do you use `if` and when `switch`?* An `if` tests any boolean condition. A `switch` compares one selector against constants, or since Java 21 against patterns. In return, the compiler can check that the cases are distinct and, for an expression, that they are exhaustive. Use a `switch` when you are branching on the value or the type of one thing, and `if` for unrelated conditions or ranges.
- *Can a `switch` mix arrow and colon labels?* No: `compiler.err.switch.mixing.case.types` [Lab: SwitchExpressionTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s02/SwitchExpressionTest.java).
- *Why `yield` and not `return` inside a switch expression block?* `return` would leave the method, and `break`, `continue` and `return` are all forbidden as jumps out of a switch expression [Doc: JLS 25 §15.28.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-15.html#jls-15.28.1). `yield` gives the value of the switch, not of the method.

**Trap to avoid.** Answering `[one] high` or `low` for `colonExpression(1)`, on the belief that switch expressions never fall through. Fall-through belongs to colon labels, in either form; only arrow labels remove it.

</details>

<a id="q07-06"></a>
### Q07.06 · Concept · Sealed classes and interfaces: `permits`, the `final`/`sealed`/`non-sealed` rule, where subclasses may live, and what the JVM enforces

An interviewer asks: "What is a sealed class? How is it different from `final`, where do its subclasses have to live, and is it only a compiler check?" A candidate answers: "It is `final` with a list of exceptions. The subclasses must be in the same file, and it is just a compile-time check, so a bytecode library can still subclass it." Give the full answer and correct the candidate.

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** A sealed class or interface names its permitted direct subtypes in a `permits` clause. Any other class that tries to extend it is rejected, first by `javac` and again by the JVM when the class is loaded. Each permitted subclass must say how the hierarchy continues: `final` (it stops), `sealed` (its own list) or `non-sealed` (open again from there). Records and enums do this implicitly. `permits` may be left out only when all subclasses are in the same source file. Otherwise they may be in other files, in the same module, or in the same package when the code is on the class path. Because the list is complete, a `switch` that handles every permitted subtype is exhaustive without `default`. The candidate is wrong on two of three points: subclasses are not limited to one file, and the JVM enforces the list for every class it defines. "`final` with exceptions" is close, but a `final` class has no subclasses, while a sealed one must have at least one.

**Full explanation.** The rules, the `javac` keys and the JVM check are [§3](#3-sealed-classes-and-interfaces). The interview points:
- **The modifier rule.** Every class with a sealed direct supertype must be declared `final`, `sealed` or `non-sealed`, "either explicitly or implicitly", so that a hierarchy is not "accidentally" reopened [Doc: JLS 25 §8.1.1.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-8.html#jls-8.1.1.2). A record is implicitly final, and an enum is implicitly final, or implicitly sealed when a constant has a body, which is why both can implement a sealed interface with no modifier [Lab: SealedRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s03/SealedRulesTest.java).
- **Where subclasses may live.** With `permits`, the subclasses may be in other files. In a named module they must be in the same module; on the class path (the unnamed module) they must be in the same package. The sealed type and its subclasses refer to each other, and the JLS wants a sealed hierarchy "within a single maintenance domain" [Doc: JLS 25 §8.1.6](https://docs.oracle.com/javase/specs/jls/se25/html/jls-8.html#jls-8.1.6). Without `permits`, the permitted subclasses are inferred from the classes with a canonical name in the same file. [Q07.07](#q07-07) puts each rule on one hierarchy.
- **What the JVM enforces.** The class file of a sealed type carries a `PermittedSubclasses` attribute [Doc: JVMS 25 §4.7.31](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-4.html#jvms-4.7.31). When the JVM derives a class whose direct supertype has that attribute and the class is not listed, it throws `IncompatibleClassChangeError` [Doc: JVMS 25 §5.3.5](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-5.html#jvms-5.3.5). In the lab, a stale subclass binary and a subclass generated at run time are both refused, and Spring's CGLIB proxy of a concrete sealed class cannot be built [Lab: SealedRuntimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s03/SealedRuntimeTest.java). What the JVM does *not* check is `switch` exhaustiveness: a newly permitted subtype reaches old code as a `MatchException` ([Q07.13](#q07-13)).
- **`sealed` versus `final`.** JEP 409 calls `final` "conceptually equivalent to `sealed` plus a `permits` clause which specifies nothing", but the two are different in the language and in the class file. A sealed type with no permitted subclass is an error (`compiler.err.sealed.class.must.have.subclasses`), and a class file has either `ACC_FINAL` or `PermittedSubclasses`, never both [Doc: JEP 409](https://openjdk.org/jeps/409) [Doc: JVMS 25 §4.7.31](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-4.html#jvms-4.7.31).
- **What the compiler gains.** A `switch` over a sealed interface, or over an abstract sealed class, is exhaustive when it covers every permitted subtype [Doc: JLS 25 §14.11.1.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.11.1.1). A cast from a sealed class to an interface becomes a compile error when every permitted subclass is final and none implements that interface. Reflection exposes the list through `Class.isSealed()` and `getPermittedSubclasses()`, which returns `null`, not an empty array, for a type that is not sealed [Lab: SealedRuntimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s03/SealedRuntimeTest.java).

**Follow-ups an interviewer will ask.**
- *Can a record be sealed?* No. A record class is implicitly final, and "it is a compile-time error if a record declaration has the modifier `abstract`, `sealed`, or `non-sealed`" [Doc: JLS 25 §8.10](https://docs.oracle.com/javase/specs/jls/se25/html/jls-8.html#jls-8.10); `javac` rejects `sealed record` [Lab: Q07OutputsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java). Records are leaves of a sealed hierarchy; the root is a sealed interface.
- *What did you do before Java 17?* A `final` class (no subclasses) or a class with only package-private constructors (subclasses only in the same package). Neither could be "public to use, closed to extend" for an interface [Doc: JEP 409](https://openjdk.org/jeps/409).
- *Can a sealed class stop a `non-sealed` subclass from being extended?* No: "a sealed class cannot prevent its permitted subclasses from doing this" [Doc: JEP 409](https://openjdk.org/jeps/409). Exhaustiveness survives, because every unknown subclass is still an instance of the `non-sealed` type.
- *Why can't a sealed type be the target of `@Transactional` or another proxy-based feature?* The JDK's `Proxy` refuses a sealed interface, and a generated subclass of a sealed class fails the JVM check; [§3](#3-sealed-classes-and-interfaces) (Framework vs language) shows what Spring does in each case.

**Trap to avoid.** "Sealing is only a compiler check." The JVM checks every class it defines against the permitted list, whoever generated the bytes; what it does not check is whether a `switch` covers the list.

</details>

<a id="q07-07"></a>
### Q07.07 · Bug hunt · Output · Five sealed hierarchies: which compile, and why?

Each of A, B, D and E is one source file; C is three files in packages `a` and `b`, compiled together on the class path. Which compile? For each that does not, what does `javac` report, and what is the fix? For E, what does `Calculator.sample()` return?

```java
// Excerpt of labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java
    // Q07.07 hierarchy A: a final class and a record (implicitly final) as the permitted subclasses.
    private static final String HIERARCHY_A = """
            sealed interface Shape permits Circle, Square {}
            final class Circle implements Shape {}
            record Square(double side) implements Shape {}
            """;
    // Q07.07 hierarchy B: Truck is permitted but says neither final, sealed nor non-sealed.
    private static final String HIERARCHY_B = """
            sealed class Vehicle permits Car, Truck {}
            final class Car extends Vehicle {}
            class Truck extends Vehicle {}
            """;
    // Q07.07 hierarchy D: permits omitted, and a local record tries to join the hierarchy.
    private static final String HIERARCHY_D = """
            sealed interface Node {}
            record Leaf(int value) implements Node {}
            record Branch(Node left, Node right) implements Node {}
            class Trees {
                static int sum(Node node) {
                    record Empty() implements Node {}
                    return switch (node) {
                        case Leaf leaf -> leaf.value();
                        case Branch branch -> sum(branch.left()) + sum(branch.right());
                    };
                }
            }
            """;
    // Q07.07 hierarchy E: an enum and a non-sealed interface as the permitted subtypes, and a class two levels
    // below the non-sealed branch.
    private static final String HIERARCHY_E = """
            sealed interface Op permits Basic, Custom {}
            enum Basic implements Op { ADD, SUBTRACT }
            non-sealed interface Custom extends Op { int apply(int a, int b); }
            class Power implements Custom {
                public int apply(int a, int b) { return (int) Math.pow(a, b); }
            }
            class SquaredPower extends Power {}
            public class Calculator {
                public static String describe(Op op) {
                    return switch (op) {
                        case Basic basic -> "basic " + basic;
                        case Custom custom -> "custom " + custom.getClass().getSimpleName();
                    };
                }
                public static String sample() {
                    return describe(Basic.ADD) + " / " + describe(new SquaredPower());
                }
            }
            """;
    private static final String EVENT = "package a; public sealed interface Event permits b.Created, b.Cancelled {}";
    private static final String CREATED = "package b; public record Created(String id) implements a.Event {}";
    private static final String CANCELLED = "package b; public record Cancelled(String id) implements a.Event {}";
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** A and E compile; `Calculator.sample()` returns `"basic ADD / custom SquaredPower"`. B fails with `compiler.err.non.sealed.sealed.or.final.expected`, because `Truck` does not say how the hierarchy continues; fix it with `final`, `sealed … permits …` or `non-sealed`. C fails with `compiler.err.class.in.unnamed.module.cant.extend.sealed.in.diff.package`, because on the class path permitted subclasses must be in the sealed type's package; move them there, or put the three files in one named module, where C compiles as written. D fails with `compiler.err.local.classes.cant.extend.sealed`, because the local record `Empty` has no canonical name and can never be permitted. Delete it, or move it to the top level of the file. At the top level it joins the inferred `permits` list, and then `sum` no longer compiles until its `switch` handles `Empty`.

**Full explanation.** One rule of [§3](#3-sealed-classes-and-interfaces) per hierarchy:
- **A.** `Circle` is `final`, and the record `Square` is implicitly final [Doc: JLS 25 §8.10](https://docs.oracle.com/javase/specs/jls/se25/html/jls-8.html#jls-8.10), so both satisfy the rule that a permitted subclass is `final`, `sealed` or `non-sealed` [Doc: JLS 25 §8.1.1.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-8.html#jls-8.1.1.2).
- **B.** `Truck` extends a sealed class and has none of the three modifiers. Being listed in `permits` is necessary but not sufficient. Which modifier to add is a design decision: `final` unless trucks are meant to be extended by other code, because `non-sealed` cannot be taken back later.
- **C.** `a.Event` is in the unnamed module, so its permitted subclasses must be in package `a` [Doc: JLS 25 §8.1.6](https://docs.oracle.com/javase/specs/jls/se25/html/jls-8.html#jls-8.1.6). `javac` reports the error once per permitted record. The same three files with `module m.events { exports a; exports b; }` compile, because inside a named module the rule is "same module", not "same package" [Lab: Q07OutputsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java). [§7](#7-the-module-system-jpms) covers modules.
- **D.** With `permits` omitted, the permitted subclasses are the classes in the same file that have a canonical name and extend `Node` [Doc: JLS 25 §8.1.6](https://docs.oracle.com/javase/specs/jls/se25/html/jls-8.html#jls-8.1.6). A local record has no canonical name, so it can never be in that list, and `javac` rejects it. Without the local record the file compiles, and the `switch` in `sum` is exhaustive with two cases. With `Empty` moved to the top level, the inferred list has three entries, and the same `switch` fails with `compiler.err.not.exhaustive` [Lab: Q07OutputsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java). Adding a subclass to a sealed type is meant to break every `switch` that does not handle it.
- **E.** `Basic` is an enum with no constant bodies, so it is implicitly final. `Custom` is a `non-sealed` interface, which reopens that branch, so `Power` needs no modifier: its direct supertype `Custom` is not sealed. `SquaredPower extends Power` is just as free. The `switch` in `describe` is still exhaustive with two cases, because every `SquaredPower` is a `Custom` [Doc: JEP 409](https://openjdk.org/jeps/409). `describe(Basic.ADD)` matches `case Basic` and prints the constant's name, and `describe(new SquaredPower())` matches `case Custom`.

The lab compiles each hierarchy, asserts each key, compiles C as a module, and calls `sample()` [Lab: Q07OutputsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java).

**Follow-ups an interviewer will ask.**
- *Could `Power` in E be declared `non-sealed`?* No. `non-sealed` requires a sealed direct supertype, and `Custom` is not sealed (`compiler.err.non.sealed.with.no.sealed.supertype`, the same rule as a `non-sealed` subclass of a `non-sealed` class in §3's table) [Doc: JLS 25 §8.1.1.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-8.html#jls-8.1.1.2).
- *In C, why does a named module allow different packages when the class path does not?* The class path is one unnamed module that anyone can add classes to, so the package is the only boundary small enough to stand for "one maintenance domain"; a named module is a declared boundary [Doc: JLS 25 §8.1.6](https://docs.oracle.com/javase/specs/jls/se25/html/jls-8.html#jls-8.1.6). At run time the JVM applies the same rule: a subclass in another run-time package of the unnamed module fails derivation unless it is public, and one in another module always fails [Doc: JVMS 25 §5.3.5](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-5.html#jvms-5.3.5).
- *Could an anonymous class implement `Node` in D?* No, for the same reason as the local record: it has no canonical name (`compiler.err.local.classes.cant.extend.sealed`) [Lab: SealedRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s03/SealedRulesTest.java).

**Trap to avoid.** Fixing B with `non-sealed` because it makes the error go away. It compiles, but it silently opens the hierarchy below `Truck` for good, and the compiler's exhaustiveness knowledge then stops at `Truck`.

</details>

<a id="q07-08"></a>
### Q07.08 · Design · Trade-off · Model a payment outcome as an algebraic data type: sealed interface, records and exhaustive `switch`, versus an enum, a class hierarchy with methods, and the visitor pattern

A checkout service calls a payment provider and gets back one of three outcomes. **Approved** carries an authorization code and the captured amount. **Declined** carries a reason and whether a retry may succeed. **Pending** means the customer must finish a bank challenge (a 3-D Secure page), and carries the challenge URL and how long it stays valid. Three parts of the system use the outcome: the web layer maps it to an HTTP status, the checkout workflow decides the next step, and the metrics code counts it. Design the type, and argue against the three alternatives the team proposes: an enum, an abstract class whose subclasses implement the operations, and a visitor.

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Make `Outcome` a sealed interface with three records, `Approved`, `Declined` and `Pending`. Each operation is then one method with an exhaustive `switch` and no `default`, in the layer that owns it. This is an **algebraic data type**: a record is a *product* (this field and that field), and the sealed interface is a *sum* (this kind or that kind). An enum fails because the kinds carry different data: you would need one class with every field, most of them `null` for most outcomes. Methods on the classes pull HTTP status codes and workflow rules into the payment types. A visitor gives the same compile-time check, but needs an `accept` method on every class and a class per operation. Choose by what changes more often. Here the set of outcomes is fixed by the provider contract, and operations get added. That is the case where a sealed type wins. An open hierarchy with methods wins when outside code must be able to add kinds.

**Full explanation.** The design question is really two: how to give each outcome its own data, and how to make the compiler check that every operation handles every outcome. [§3](#3-sealed-classes-and-interfaces) gives the vocabulary, and [§5](#5-pattern-matching-for-switch-guards-dominance-null-and-exhaustiveness) gives the `switch` rules.

1. **Each kind carries only its own data.** A record per kind makes illegal states impossible to build: an `Approved` has no decline reason, and a `Declined` has no authorization code. JEP 409 names the combination: "record classes allow us to express product types, and sealed classes allow us to express sum types" [Doc: JEP 409](https://openjdk.org/jeps/409).
2. **The set of kinds is closed.** `permits Approved, Declined, Pending` lists every kind, and the JVM refuses any other class that tries to implement `Outcome` ([Q07.06](#q07-06)).
3. **Each operation is exhaustive.** A `switch` over `Outcome` with a case per record needs no `default`. When a fourth kind is added, every such `switch` stops compiling until it handles the new kind. In the lab, adding `Refunded` to the `permits` list gives `compiler.err.not.exhaustive` in the status mapping [Lab: Q07OutputsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java).
4. **Operations live where they belong.** The HTTP mapping goes in the web layer, and the next-step rule goes in the checkout service. The outcome types stay plain data, with no dependency on either layer.

The alternatives, each judged on the same points:

| Design | Per-kind data | Compiler checks every kind is handled | Adding a kind | Adding an operation |
|---|---|---|---|---|
| Enum `APPROVED, DECLINED, PENDING` plus fields on one result class | No: one class holds every field, and most are `null` for a given status | Only for an enum `switch` expression, and never for the fields | A constant, plus more nullable fields | A `switch` or a method on the enum |
| Sealed interface + records + exhaustive `switch` | Yes | Yes, for every `switch` without `default` | Every `switch` fails to compile until it handles the kind | One new method |
| Abstract class, each subclass implements `httpStatus()`, `nextStep()` … | Yes | Yes, for the abstract methods; not for any `switch` over the open type | One class, no other change | A method in every class, and the types now depend on the web layer |
| Visitor (`accept` + one `visit` method per kind) | Yes | Yes: each visitor must implement every `visit` method | A class, a `visit` method, and every visitor fails to compile until it implements it | One visitor class |

The lab checks the two compile-time claims that matter. First, the visitor gives the same guarantee as the `switch`: after `visitRefunded` is added to the visitor interface, the existing status visitor fails with `compiler.err.does.not.override.abstract`. Second, the guarantee needs the type to be sealed: the same two-case `switch` over an open (not sealed) `Outcome` interface fails with `compiler.err.not.exhaustive`, so it would need a `default` [Lab: Q07OutputsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java). JEP 441 calls such a `default`, in a `switch` that could be exhaustive, "pernicious, since the compiler can do a better job of checking exhaustiveness without one" [Doc: JEP 441](https://openjdk.org/jeps/441).

When each design wins:
- **Enum:** when the kinds carry no data of their own. `DeclineReason` below is an enum, and it is the right type for it.
- **Sealed type + records:** when the kinds are fixed by the domain or by a contract, and new operations keep appearing in different layers. That is this case.
- **Methods on an open hierarchy:** when the behavior belongs to the data, and other code must be able to add kinds (a plugin per payment provider, say). No `switch` over that type can be exhaustive, so do not write one.
- **Visitor:** when the hierarchy cannot be sealed, for example because it predates Java 17 or is in a library you cannot change, or when the code base cannot yet use pattern `switch` (final only since Java 21).

**Code.** The approach: one sealed interface with three records, and two operations, each one `switch` without `default` that reads only the components it needs.

1. Declare `Outcome` sealed, with the three records as its permitted subtypes.
2. Map to an HTTP status: a guarded record pattern sends a suspected-fraud decline to 403, before the general `Declined` case sends the rest to 402.
3. Decide the next step: deconstruct each record, and use the `retryable` component as a guard.

```java
// Excerpt of labs/java-language/src/main/java/dev/interview/javalanguage/m07/outputs/Q07_08.java
    public enum DeclineReason {
        INSUFFICIENT_FUNDS,
        CARD_EXPIRED,
        SUSPECTED_FRAUD,
        ISSUER_UNAVAILABLE
    }

    public sealed interface Outcome permits Approved, Declined, Pending {}

    public record Approved(String authorizationCode, long capturedCents) implements Outcome {}

    public record Declined(DeclineReason reason, boolean retryable) implements Outcome {}

    public record Pending(String challengeUrl, Duration expiresIn) implements Outcome {}

    // Presentation concern: lives in the web layer, not in the outcome types.
    public static int httpStatus(Outcome outcome) {
        return switch (outcome) {
            case Approved _ -> 200;
            case Declined(var reason, var _) when reason == DeclineReason.SUSPECTED_FRAUD -> 403;
            case Declined _ -> 402;
            case Pending _ -> 202;
        };
    }

    // Workflow concern: lives in the checkout service.
    public static String nextStep(Outcome outcome) {
        return switch (outcome) {
            case Approved(var code, var cents) -> "ship: captured " + cents + " cents, auth " + code;
            case Declined(var reason, var retryable) when retryable -> "retry later: " + reason;
            case Declined(var reason, var _) -> "ask for another payment method: " + reason;
            case Pending(var url, var expiresIn) -> "redirect to " + url + " within " + expiresIn.toMinutes() + " min";
        };
    }
```

The visitor version of `httpStatus` needs an `accept` method in each record and a class for the operation:

```java
// Excerpt of labs/java-language/src/main/java/dev/interview/javalanguage/m07/outputs/Q07_08Visitor.java
    public interface OutcomeVisitor<R> {
        R visitApproved(Approved approved);

        R visitDeclined(Declined declined);

        R visitPending(Pending pending);
    }

    public interface Outcome {
        <R> R accept(OutcomeVisitor<R> visitor);
    }

    public record Approved(String authorizationCode, long capturedCents) implements Outcome {
        @Override
        public <R> R accept(OutcomeVisitor<R> visitor) {
            return visitor.visitApproved(this);
        }
    }

    public record Declined(DeclineReason reason, boolean retryable) implements Outcome {
        @Override
        public <R> R accept(OutcomeVisitor<R> visitor) {
            return visitor.visitDeclined(this);
        }
    }

    public record Pending(String challengeUrl, Duration expiresIn) implements Outcome {
        @Override
        public <R> R accept(OutcomeVisitor<R> visitor) {
            return visitor.visitPending(this);
        }
    }

    static final class HttpStatus implements OutcomeVisitor<Integer> {
        @Override
        public Integer visitApproved(Approved approved) {
            return 200;
        }

        @Override
        public Integer visitDeclined(Declined declined) {
            return declined.reason() == DeclineReason.SUSPECTED_FRAUD ? 403 : 402;
        }

        @Override
        public Integer visitPending(Pending pending) {
            return 202;
        }
    }

    public static int httpStatus(Outcome outcome) {
        return outcome.accept(new HttpStatus());
    }
```

In the lab, both versions return 200, 402, 402, 403 and 202 for an approval, two ordinary declines, a fraud decline and a pending challenge, and `nextStep` returns one documented sentence per outcome [Lab: Q07OutputsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java).

**Follow-ups an interviewer will ask.**
- *The provider adds a fourth outcome next year. What happens?* If the service owns the type, adding the record makes every `switch` over `Outcome` a compile error until it handles the new kind, which is the reason for the design. If `Outcome` is in a library that other services use, their binaries still link, and each `switch` they compiled earlier throws `MatchException` for the new kind until they are rebuilt ([Q07.13](#q07-13)). The JLS calls adding a permitted subclass a "migration incompatible change" [Doc: JLS 25 §13.4.2.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-13.html#jls-13.4.2.1).
- *Why not `default -> 500` in `httpStatus`, to be safe?* Because then a new outcome compiles, and goes silently to 500. Without the `default`, it is a compile error in the one place that must decide ([§5](#5-pattern-matching-for-switch-guards-dominance-null-and-exhaustiveness)).
- *Could `Outcome` be an abstract sealed class with a shared field, such as the provider's transaction ID?* Yes. An `abstract` sealed class is covered by its permitted subclasses just like an interface. But a record cannot extend a class (its direct superclass is always `java.lang.Record`) [Doc: JLS 25 §8.10](https://docs.oracle.com/javase/specs/jls/se25/html/jls-8.html#jls-8.10), so the subtypes would become ordinary final classes, and you would write their `equals` and `hashCode` yourself. A component repeated in each record, or a method declared in the interface that each record implements, usually costs less ([02 §6](02-java-equality-immutability-records.md#6-records)).
- *How does the enum design go wrong in practice?* The result class has `authorizationCode`, `declineReason` and `challengeUrl`, all nullable, and every reader has to know which field is set for which status. Nothing stops a `DECLINED` result that carries an authorization code. The compiler checks the `switch` on the status, but not the fields that go with each status.

**Trap to avoid.** Answering "sealed types replace polymorphism". They replace it for a closed set of kinds whose operations live outside the types. For an open set of kinds whose behavior belongs to the data, a polymorphic method is still the better design, and no `switch` over that type can ever be exhaustive.

</details>

<a id="q07-09"></a>
### Q07.09 · Output · Pattern matching for `instanceof`: where is the binding in scope, and what happens with `null`?
<!-- ledger: core-java-240-01-36, core-java-pdf-03-24 -->

What does `main` print? Then: of the two lines below, which compiles, and why?

```java
// Excerpt of labs/java-language/src/main/java/dev/interview/javalanguage/m07/outputs/Q07_09.java
    static String label = "field";

    private Q07_09() {}

    static String describe(Object o) {
        if (o instanceof String label && label.length() > 3) {
            return "long text " + label;
        }
        return "other, label = " + label;
    }

    static int lengthOrZero(Object o) {
        if (!(o instanceof String text)) {
            return 0;
        }
        return text.length();
    }

    static String trimmed(Object o) {
        if (o instanceof String s) {
            s = s.strip();
            return "[" + s + "]";
        }
        return "[]";
    }

    static String sign(Object o) {
        return !(o instanceof Integer i) || i <= 0 ? "not a positive int" : "positive int " + i;
    }

    public static void main(String[] args) {
        System.out.println(describe("hello"));
        System.out.println(describe("hi"));
        System.out.println(describe(null));
        System.out.println(lengthOrZero("four") + " " + lengthOrZero(null));
        System.out.println(trimmed("  x  ") + trimmed(null));
        System.out.println(sign(5) + ", " + sign(-3) + ", " + sign("5"));
    }
```

```java
boolean a = o instanceof String s || s.isEmpty();
boolean b = !(o instanceof String s) || s.isEmpty();
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).**

```text
long text hello
other, label = field
other, label = field
4 0
[x][]
positive int 5, not a positive int, not a positive int
```

A pattern variable exists only where the match is certain. In `describe("hi")` the pattern matches, but `label.length() > 3` is false, so the `if` body does not run. After the `if`, the binding is out of scope, and `label` means the static field again. `null` never matches a top-level pattern, so `describe(null)` and `lengthOrZero(null)` take the "no match" path without a `NullPointerException`. Line `b` compiles and line `a` does not: after `||`, the right side runs only when the left side was false, so a binding from a plain `instanceof` on the left is not in scope there (`compiler.err.cant.resolve.location`), while a binding from a negated one is.

**Full explanation.** The rules are [§4](#4-pattern-matching-instanceof-record-patterns-and-unnamed-patterns)'s flow scoping; each call shows one:
- **`describe("hello")`.** The pattern matches and the length test is true, so both conditions of `&&` hold and the binding is in scope in the body. In `a && b`, a variable introduced by `a` when true is in scope in `b` [Doc: JLS 25 §6.3.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-6.html#jls-6.3.1).
- **`describe("hi")`.** The match succeeds, but the `&&` is false. The `if` can complete normally, so no binding is in scope after it [Doc: JLS 25 §6.3.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-6.html#jls-6.3.2), and the simple name `label` resolves to the field. A pattern variable may shadow a field, but not another local variable [Doc: JEP 394](https://openjdk.org/jeps/394). This is the trap in the question: the name looks bound to `"hi"`, but it is not.
- **`describe(null)` and `lengthOrZero(null)`.** When the left operand is `null`, `instanceof` is `false`, with or without a pattern, and no pattern variable is initialized [Doc: JLS 25 §15.20.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-15.html#jls-15.20.2). That is why the pattern form needs no `null` check in front of it.
- **`lengthOrZero("four")`.** The negated test returns early, so the `if` cannot complete normally when the match fails, and `text` is in scope for the rest of the method.
- **`trimmed`.** Since Java 16 a pattern variable is an ordinary local variable that can be assigned, unless it is declared `final` [Doc: JEP 394](https://openjdk.org/jeps/394). `trimmed(null)` returns `"[]"`.
- **`sign`.** In `a || b`, a variable that `a` introduces when *false* is in scope in `b`, and `!(o instanceof Integer i)` is false exactly when `o` is an `Integer`. The whole condition is then false only when both sides are false, so `i` is also in scope in the third operand of `?:` [Doc: JLS 25 §6.3.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-6.html#jls-6.3.1). `sign(5)` takes it, `sign(-3)` and `sign("5")` do not.

The two lines follow the same `||` rule: in `a`, `s` would be needed exactly when the match failed, so it is not in scope; in `b`, the right side runs only when the match succeeded. The lab asserts the six lines, the error key for `a`, and that `b` compiles [Lab: Q07OutputsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java).

**Follow-ups an interviewer will ask.**
- *What does `instanceof` without a pattern do, and what may its right side be?* It tests whether the left operand is non-`null` and could be cast to the reference type on the right without a `ClassCastException`. A test that could never be true, such as an `Integer` tested against `String`, is a compile-time error, and that rule did not change with patterns [Doc: JLS 25 §15.20.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-15.html#jls-15.20.2) [Lab: PatternScopeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s04/PatternScopeTest.java). Older material that shows the operator with `new Integer(5)` uses a constructor `[Deprecated since Java 9 — use Integer.valueOf]` [Src: JDK 25, Integer](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Integer.java). Write `Integer.valueOf(5)`, or let autoboxing do it ([02 §8](02-java-equality-immutability-records.md#8-value-based-classes-and-identity)).
- *Is a pattern `instanceof` slower than a test and a cast?* No. `javac` emits the same `instanceof`, `checkcast` and store instructions for both, with no `invokedynamic` [Lab: PatternScopeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s04/PatternScopeTest.java).
- *Can you test against a generic type, such as `o instanceof List<String> l`?* Only when the cast is checked at compile time: a `List<Integer>` may be tested against `ArrayList<Integer> a`, but an `Object` cannot be tested against `List<String> l` (`compiler.err.instanceof.reifiable.not.safe`), because erasure leaves no type argument to test at run time [Lab: Q07OutputsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java). Erasure is [03](03-java-generics.md)'s topic.
- *Would `if (o instanceof String s) { … } else { s.length(); }` compile?* No. `s` is introduced when the test is true, so it is in scope in the `then` branch only [Lab: PatternScopeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s04/PatternScopeTest.java).

**Trap to avoid.** Answering `other, label = hi` for the second line. The pattern matched, but the binding's scope ends with the `if`, and after it the same name means the field.

</details>

<a id="q07-10"></a>
### Q07.10 · Concept · Record patterns, nested deconstruction, `var` in patterns, and unnamed variables and patterns
<!-- ledger: core-java-240-02-07 -->

An interviewer shows `payload instanceof Order(var _, Customer(var _, Address(var _, String country)), var _)` and asks: "What does this do, and what can go wrong?" A candidate answers: "It is a shortcut for reading fields. It reads the fields directly, so the ignored ones cost nothing. `var` here means `Object`. If the customer is `null` you get a `NullPointerException`, and `country` is never `null` after a match. The underscore is just a naming convention, like in Scala." Explain record patterns, and correct each claim.

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** A record pattern matches a value when it is an instance of the record class and each component, read through its accessor, matches the nested pattern in its place. On a match, the pattern variables are bound. The pattern above tests three types and extracts one field in one expression. All five of the candidate's claims are wrong. Matching calls the accessors, every one of them, left to right, including those for the `var _` components. `var` takes the component's declared type. A `null` customer simply makes the match fail, because `null` never matches a record pattern. `country` can be `null`, because `String country` is total for a `String` component. Finally, `_` has been a real language feature since Java 22, an unnamed variable or pattern that cannot be read; before that, `_` alone was a compile error from Java 9.

**Full explanation.** The rules, with their lab tests, are in [§4](#4-pattern-matching-instanceof-record-patterns-and-unnamed-patterns). Taking the claims in order:
- **"It reads the fields directly."** The component values are obtained "by invoking the accessor method" of each component, and the variables are bound "only if all the patterns in the list match" [Doc: JLS 25 §14.30.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.30.2). In the lab, a record with logging accessors shows one call per component, left to right; matching stops at the first component that does not fit. If an accessor throws, the match throws `MatchException`, with the accessor's exception as its cause, even for a component written `_` [Lab: RecordPatternTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s04/RecordPatternTest.java) [Lab: UnnamedVariablesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s04/UnnamedVariablesTest.java).
- **"`var` means `Object`."** `var` is allowed only directly inside a record pattern, and it takes the component's type [Doc: JLS 25 §14.30.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.30.1). For a generic record, the type arguments are inferred: against a `Box<Box<String>>`, `Box(Box(var s))` binds `s` as a `String` [Doc: JEP 440](https://openjdk.org/jeps/440) [Lab: RecordPatternTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s04/RecordPatternTest.java).
- **"A `null` customer throws."** "The null reference does not match a record pattern", nested or not, so the whole pattern fails, and the `instanceof` is `false` [Doc: JLS 25 §14.30.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.30.2). This is where the pattern beats a getter chain: the `null` checks are part of the match, so none can be forgotten.
- **"`country` is never `null`."** A nested type pattern that is unconditional (total) for the component's type matches `null` too, and the same holds for `var` and `_`. So an address without a country code matches, and `country` is `null` [Doc: JLS 25 §14.30.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.30.3). §4's `OrderCountry` wraps it with `Optional.ofNullable` for that reason.
- **"`_` is a convention."** Since Java 22, `_` declares an unnamed variable (a local, a resource, a loop variable, a `catch` parameter, a lambda parameter), an unnamed pattern variable (`String _`), or the unnamed pattern, a bare `_` that "can only appear directly in the component pattern list of a record pattern" and means the same as `var _` [Doc: JEP 456](https://openjdk.org/jeps/456) [Doc: JLS 25 §14.30.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.30.1). It places no name in scope, so the compiler rejects any read of it. Its history explains the misconception: `_` was an identifier until Java 8, which warned, and a compile error from Java 9 to 21 [Doc: JEP 456](https://openjdk.org/jeps/456). The lab reproduces each step with `--release 8`, `21` and `22` [Lab: UnnamedVariablesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s04/UnnamedVariablesTest.java). It is still not an ordinary identifier: a field or method parameter named `_` is rejected.

The rest of the rules an interviewer may probe: the number of component patterns must equal the number of record components, only record classes can be deconstructed, and the same name cannot be bound twice in one pattern. Each gives its own `javac` key in the lab [Lab: RecordPatternTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s04/RecordPatternTest.java). For a type pattern, `javac` emits a plain `instanceof` and `checkcast`; for a record pattern, it adds one accessor call per component and an exception handler that builds the `MatchException`. Neither uses `invokedynamic`, which belongs to pattern `switch` ([Q07.12](#q07-12)).

**Follow-ups an interviewer will ask.**
- *Can a record pattern be used in an enhanced `for` header, as in `for (Point(int x, int y) : points)`?* Not in any final release. The Java 20 preview allowed it [Doc: JEP 432](https://openjdk.org/jeps/432), and JEP 440 removed it from the final version in Java 21 [Doc: JEP 440](https://openjdk.org/jeps/440). `javac` 25 does not parse it [Lab: Q07OutputsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java). Deconstruct inside the loop body instead.
- *Can `case _ ->` be the catch-all of a `switch`?* No. A bare `_` is allowed only as a component of a record pattern, and `javac` rejects the `case` with `compiler.err.use.of.underscore.not.allowed.non.variable` [Lab: Q07OutputsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java). Write `default`, or `case Object _` when the type should be explicit.
- *When does `_` pay off in a `switch`?* When one label lists several types that are handled the same way: `case Integer _, String _` compiles since Java 22. A label with several patterns may not bind variables, so the unnamed pattern variable is what makes it possible ([§5](#5-pattern-matching-for-switch-guards-dominance-null-and-exhaustiveness)).
- *A record overrides an accessor to return a defensive copy. Does that matter for patterns?* Yes: every match that reaches that component calls it, and copies the collection again. Keep the accessors of matched records cheap, and free of side effects ([§4](#4-pattern-matching-instanceof-record-patterns-and-unnamed-patterns)).

**Trap to avoid.** Calling `.length()` on a nested `String` binding right after a successful match, and assuming it cannot be `null`. A total nested pattern lets `null` through. Only the record patterns themselves, and top-level patterns, reject `null`.

</details>

<a id="q07-11"></a>
### Q07.11 · Output · A pattern `switch` with guards, `case null` and overlapping types: which label runs, and which version does not compile?

What does `main` print? Then consider five edits, each made alone to this file. Which do not compile, with which `javac` error, and what changes for the ones that do?
- **A.** Move `case CharSequence cs` above the two `String` labels.
- **B.** In `bucket`, move `case 0` to the end.
- **C.** In `bucket`, swap `case 0` and the guarded `case Integer i when i < 0`.
- **D.** Delete the `default` line in `classify`.
- **E.** Delete the `case null` line in `classify`.

```java
// Excerpt of labs/java-language/src/main/java/dev/interview/javalanguage/m07/outputs/Q07_11.java
    static String classify(Object o) {
        return switch (o) {
            case null -> "null";
            case String s when s.isEmpty() -> "empty string";
            case String s -> "string of " + s.length();
            case CharSequence cs -> "char sequence of " + cs.length();
            case Integer i when i > 10 -> "big int";
            case Integer i -> "int " + i;
            default -> "other " + o.getClass().getSimpleName();
        };
    }

    static String bucket(Integer n) {
        return switch (n) {
            case 0 -> "zero";
            case Integer i when i < 0 -> "negative";
            case Integer i -> "positive " + i;
        };
    }

    public static void main(String[] args) {
        Object[] inputs = {null, "", "abc", new StringBuilder("xy"), 42, 7, 3.5, 'c'};
        for (Object input : inputs) {
            System.out.println(classify(input));
        }
        System.out.println(bucket(0) + ", " + bucket(-5) + ", " + bucket(5));
        try {
            bucket(null);
        } catch (NullPointerException e) {
            System.out.println("bucket(null): " + e.getClass().getSimpleName() + ", message " + e.getMessage());
        }
    }
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).**

```text
null
empty string
string of 3
char sequence of 2
big int
int 7
other Double
other Character
zero, negative, positive 5
bucket(null): NullPointerException, message null
```

The first label that applies wins, and a guard that is `false` moves the search on to the next label: `"abc"` fails the empty-string guard and takes `case String s`, and 7 fails `i > 10` and takes `case Integer i`. A `StringBuilder` is a `CharSequence` but not a `String`, so it reaches the third label. `bucket` has no `case null`, so `bucket(null)` throws a `NullPointerException` with no message before any label is tried. A and B do not compile (`compiler.err.pattern.dominated`), and neither does D (`compiler.err.not.exhaustive`). C compiles and returns the same results. E compiles, but then `classify(null)` throws a `NullPointerException`, because `default` never matches `null`.

**Full explanation.** The search order is JLS §14.11.1.2's, explained in [§5](#5-pattern-matching-for-switch-guards-dominance-null-and-exhaustiveness): a `null` selector can be taken only by `case null`; otherwise the first label in source order that applies, with its guard `true`; otherwise `default` [Doc: JLS 25 §14.11.1.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.11.1.2). Walking the inputs:
- `null` takes `case null`. `""` matches `case String s` and its guard. `"abc"` matches the same pattern, the guard is `false`, and the search continues with the next label, the unguarded `case String s`.
- `new StringBuilder("xy")` fails both `String` labels and matches `case CharSequence cs`.
- 42 passes the `i > 10` guard. 7 fails it and goes on to `case Integer i`.
- `3.5` (a `Double`) and `'c'` (a `Character`) match no pattern and go to `default`.
- `bucket(0)` takes the constant label; -5 takes the guarded label; 5 fails the guard and takes `case Integer i`.
- `bucket(null)`: without `case null`, the compiled code calls `Objects.requireNonNull` on the selector before the search starts, and that method throws a `NullPointerException` without a message [Lab: PatternSwitchCompiledFormTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s05/PatternSwitchCompiledFormTest.java).

The edits, against the dominance and exhaustiveness rules of JLS §14.11.1 [Doc: JLS 25 §14.11.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.11.1):
- **A.** An unguarded `case CharSequence cs` takes every `String`, so both `String` labels after it are dominated, and `javac` reports `compiler.err.pattern.dominated` twice, once per label.
- **B.** An unguarded `case Integer i` dominates every later constant of type `Integer`, so `case 0` at the end can never run: `compiler.err.pattern.dominated`.
- **C.** A guarded label dominates no constant, because JLS 21 and 25 apply that rule only to an unguarded pattern. So C compiles, and 0 fails the `i < 0` guard and reaches `case 0`, as before. (JEP 441's prose states a stricter rule; [§5](#5-pattern-matching-for-switch-guards-dominance-null-and-exhaustiveness) explains the difference, and `javac` follows the JLS.)
- **D.** A `switch` expression over `Object` is exhaustive only with an unconditional pattern or a `default`; the guarded labels never count: `compiler.err.not.exhaustive`.
- **E.** `case null` is optional, and `default` "does not match a null selector" [Doc: JEP 441](https://openjdk.org/jeps/441). The edited `classify` still returns `other Double` for 3.5, but throws a `NullPointerException` for `null`, whose top stack frame is `Objects.requireNonNull`.

The lab asserts the ten lines, then compiles each edit from the real source file: the error keys for A, B and D, the `bucket` results for C, and the exception and its top frame for E [Lab: Q07OutputsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java).

**Follow-ups an interviewer will ask.**
- *How many times does a guard run?* Once for each selector that matches its pattern, and never for one that does not: in the lab, a counting guard on a `String` label runs once per `String` and never for an `Integer` [Lab: PatternSwitchRuntimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s05/PatternSwitchRuntimeTest.java). Here, `i > 10` runs for 42 and 7 only.
- *What does a guard that throws do?* The `switch` "completes abruptly for the same reason", so the guard's exception leaves the `switch` unwrapped, and the search does not continue [Doc: JEP 441](https://openjdk.org/jeps/441) [Lab: PatternSwitchRuntimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s05/PatternSwitchRuntimeTest.java).
- *Could `classify` use `case 42 ->` for one number?* No. A constant label needs a selector of type `char`, `byte`, `short`, `int`, `Character`, `Byte`, `Short`, `Integer` or `String` [Doc: JLS 25 §14.11.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.11.1), and on `Object` `javac` reports `compiler.err.constant.label.not.compatible` [Lab: Q07OutputsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java). Write `case Integer i when i == 42` instead. The classic constant-label rules are [Q01.09](01-java-oop-fundamentals.md#q01-09)'s.
- *Which label order should a team adopt?* Constants first, then guarded patterns, then unguarded patterns, then `default`. That is the only order in which every label can be reached, and the compiler rejects most others ([§5](#5-pattern-matching-for-switch-guards-dominance-null-and-exhaustiveness)).

**Trap to avoid.** Expecting the most specific label to win, as in overload resolution. The `switch` takes the first label that applies in source order; the compiler rejects an order only when it can prove a label unreachable, as in A and B, and it never looks inside guards.

</details>

<a id="q07-12"></a>
### Q07.12 · Concept · Exhaustiveness: when a `switch` must cover every case, how the compiler checks sealed types and record patterns, and how a pattern `switch` compiles

An interviewer asks three things. Which `switch` constructs must cover every possible value, and which may skip some? How does `javac` decide that a set of labels covers a sealed type or a record type? And what does a pattern `switch` look like in bytecode: a chain of `instanceof` tests, or something else?

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** A `switch` expression must always be exhaustive. A `switch` statement must be exhaustive only when it is *enhanced*: when it uses a pattern or `case null`, or when its selector type is not one of the legacy ones (`char`, `byte`, `short`, `int`, their wrappers, `String`, or an enum). The compiler checks coverage from the unguarded labels only, because it cannot know when a guard is true. A `default` or an unconditional pattern covers everything. An enum is covered when every constant is named. A sealed interface or abstract sealed class is covered when every permitted subtype is. A record type is covered when record patterns cover each component, and several patterns can combine to do it. Exhaustiveness is checked at compile time only, so `javac` adds a synthetic default that throws `MatchException` for a value it did not know about. A pattern `switch` compiles to one `invokedynamic` call site bootstrapped by `SwitchBootstraps.typeSwitch`. The call returns the index of the first label that fits, and a `tableswitch` jumps to that label's code. A guard that is `false` calls the same site again, starting after its own label.

**Full explanation.** Each part with its rule:
- **Which constructs.** The JLS defines an enhanced `switch` statement as one where "the type of the selector expression is not `char`, `byte`, `short`, `int`, `Character`, `Byte`, `Short`, `Integer`, `String`, or an enum type", or where "there is a case pattern or null literal associated with the switch block", and only those statements, plus every `switch` expression, must be exhaustive [Doc: JLS 25 §14.11.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.11.2). The rule kept old code compiling, since a Java 8 statement over a `String` or an enum never had to cover every value ([§2](#2-var-and-switch-expressions)). The consequence surprises people: adding `case null` to such a statement makes it enhanced, and then it must be exhaustive. In the lab, a `String` statement with `case null` and `case "start"` fails with `compiler.err.not.exhaustive.statement`, and the same statement without `case null` compiles [Lab: Q07OutputsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java).
- **How coverage is decided.** JLS §14.11.1.1 checks whether the *unguarded* labels cover the selector type, using rules that recurse into the type's structure [Doc: JLS 25 §14.11.1.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.11.1.1). For a sealed interface, or an `abstract` sealed class, the permitted subtypes are covered one by one, and subtypes that cannot be instances of the selector's parameterization are skipped. For a record type, the compiler groups the record patterns and checks that their component patterns, together, cover each component type. Guards never count: two labels `case Integer i when i < 0` and `case Integer i when i >= 0` cover every `Integer` in fact, but the lab's `switch` with only those two fails with `compiler.err.not.exhaustive` [Lab: Q07OutputsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java). [§5](#5-pattern-matching-for-switch-guards-dominance-null-and-exhaustiveness) has the full list, with a lab test per rule, including the `Pair` example where three record patterns do *not* cover a pair of two sealed components.
- **What exhaustiveness does not promise.** It is "a compile-time approximation of true run-time exhaustiveness": a subtype or enum constant can appear after compilation, so the compiler inserts "a synthetic default clause that throws" [Doc: JEP 441](https://openjdk.org/jeps/441). The exception is `MatchException` [Doc: JLS 25 §15.28.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-15.html#jls-15.28.2). The JVM does not re-check switches when classes change [Doc: JLS 25 §13.4.2.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-13.html#jls-13.4.2.1); [Q07.13](#q07-13) is the incident.
- **The compiled form.** In the lab's `javac` 25 output: without `case null`, a call to `Objects.requireNonNull(selector)` comes first. Then one `invokedynamic`, bootstrapped by `java.lang.runtime.SwitchBootstraps.typeSwitch` (or `enumSwitch` for an enum selector with a pattern label), takes the selector and a restart index. Its static arguments are the labels in source order. The result feeds a `tableswitch` or `lookupswitch`, and a failed guard stores its label's index plus one as the new restart index and jumps back to the same `invokedynamic` [Lab: PatternSwitchCompiledFormTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s05/PatternSwitchCompiledFormTest.java). The bootstrap's contract is in its Javadoc: -1 for `null`, otherwise "the index of the first element in the labels array starting from the restart index" that matches, and "the length of the labels array" when none does [Src: JDK 25, java.lang.runtime.SwitchBootstraps](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/runtime/SwitchBootstraps.java). How the JDK implements the test chain behind the call site is not part of that contract ([§5](#5-pattern-matching-for-switch-guards-dominance-null-and-exhaustiveness)).

**Code.** The approach: three small `switch` constructs that each isolate one coverage rule, compiled in the lab with `--release 25`.

1. A `switch` statement over a `String` with `case null`: enhanced, so it must be exhaustive, and it is not. The same statement without `case null` is a legacy statement, which may skip values.
2. Two record patterns over `Box(Object content)`: `Box(Object o)` is unconditional for the component, so the pair covers `Box` without `default`.
3. Two guarded labels that cover every `Integer` in fact, but not for the compiler.

```java
// Excerpt of labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java
    // Q07.12: case null makes a switch statement enhanced, and an enhanced statement must be exhaustive.
    private static final String STATEMENT_WITH_CASE_NULL = """
            class Commands {
                static void run(String command) {
                    switch (command) {
                        case null -> System.out.println("no command");
                        case "start" -> System.out.println("starting");
                    }
                }
            }
            """;
    private static final String STATEMENT_WITHOUT_CASE_NULL = """
            class Commands {
                static void run(String command) {
                    switch (command) {
                        case "start" -> System.out.println("starting");
                    }
                }
            }
            """;
    private static final String RECORD_PATTERNS_COVER_BOX = """
            record Box(Object content) {}
            class Boxes {
                static int kind(Box box) {
                    return switch (box) {
                        case Box(String s) -> 1;
                        case Box(Object o) -> 2;
                    };
                }
            }
            """;
    private static final String GUARD_DOES_NOT_COUNT = """
            class Signs {
                static String sign(Integer n) {
                    return switch (n) {
                        case Integer i when i < 0 -> "negative";
                        case Integer i when i >= 0 -> "non-negative";
                    };
                }
            }
            """;
```

The lab asserts `compiler.err.not.exhaustive.statement` for the first statement, success for the second and for `Boxes`, and `compiler.err.not.exhaustive` for `Signs` [Lab: Q07OutputsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java).

**Follow-ups an interviewer will ask.**
- *Is `case Object o` the same as `default`?* For coverage, both make the `switch` exhaustive. They differ in two ways. `case Object o` is a pattern, so it binds a variable and counts in dominance: a `default` after it is an error (`compiler.err.unconditional.pattern.and.default`). And neither matches `null`; only `case null` does ([§5](#5-pattern-matching-for-switch-guards-dominance-null-and-exhaustiveness)).
- *Why compile to `invokedynamic` instead of a chain of `instanceof` tests?* The bytecode then states only "which label fits first, from this index", and the JDK chooses at link time how to compute it; in JDK 25, `typeSwitch` generates the test code once per call site, as a hidden class [Src: JDK 25, java.lang.runtime.SwitchBootstraps](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/runtime/SwitchBootstraps.java). A later JDK can therefore change that strategy without the class being recompiled. A classic `switch` over constants needs no call site at all, and the lab finds none in it ([§5](#5-pattern-matching-for-switch-guards-dominance-null-and-exhaustiveness)).
- *Does a type pattern in `instanceof` also use `invokedynamic`?* No. A type pattern compiles to `instanceof` and `checkcast`, and a record pattern adds accessor calls; only pattern `switch` uses a call site ([§4](#4-pattern-matching-instanceof-record-patterns-and-unnamed-patterns)).
- *Why does an exhaustive enum `switch` compiled for Java 17 fail differently?* Its synthetic default throws `IncompatibleClassChangeError`. JEP 433 (a Java 20 preview, final in Java 21 through JEP 441) changed it to `MatchException` [Doc: JEP 433](https://openjdk.org/jeps/433). In the lab, `javac` 25 emits the first with `--release 17` and the second with `--release 21`, so the exception depends on the release the code was compiled for, not on the JVM that runs it [Lab: Q07OutputsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java). [Q07.13](#q07-13) uses both.

**Trap to avoid.** Saying that guards can make a `switch` exhaustive. Coverage is computed from unguarded labels only, so a `switch` whose guards obviously cover every value still needs an unguarded final label or a `default`.

</details>

<a id="q07-13"></a>
### Q07.13 · Production scenario · `MatchException` in production after a dependency upgrade, in code that has not changed

*As the interviewer frames it:* "Our settlement service consumes payment events. Last night's release only upgraded `events-api`, the shared library that defines the sealed `PaymentEvent` type, from 2.3 to 2.4, to pick up a security fix. The build was green. Since the deploy, about 2% of events fail with `java.lang.MatchException`, with no message and no 'Caused by'. The top stack frame is `Ledger.signedCents`, in `billing-rules`, an internal library our team published three months ago and has not touched since. The other 98% of events are processed normally. What happened, how do you prove it, and how do you stop it from happening again?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** `events-api` 2.4 almost certainly added a permitted subtype to `PaymentEvent`. `billing-rules` was compiled against 2.3, so its exhaustive `switch` has no case for the new kind. The JVM does not re-check old switches against new subtypes, so the new events reach the synthetic default that `javac` generated, and it throws a `MatchException` with no message and no cause. The service build stayed green because the service's own code never switches over `PaymentEvent`, and the `billing-rules` JAR was not recompiled. To prove it, compare the `PermittedSubclasses` attribute of `PaymentEvent` in the two JARs, and check the types of the failing events. Mitigate by rolling back to 2.3 if the security fix allows, or by shipping a `billing-rules` release that handles the new kind. To prevent a repeat, rebuild and test every library that switches over the sealed type whenever the type's library changes, and treat a new permitted subtype as a breaking change in the API's version number.

**Full explanation.**

*What the symptoms tell you.* A `MatchException` means a pattern or exhaustive `switch` found no label for a non-`null` value [Doc: JLS 25 §15.28.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-15.html#jls-15.28.2). It has two common sources, and the stack trace tells them apart. When a record accessor throws during matching, the `MatchException` carries that exception as its cause ([§4](#4-pattern-matching-instanceof-record-patterns-and-unnamed-patterns)) [Lab: RecordPatternTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s04/RecordPatternTest.java). When the synthetic default throws, it has no message and no cause, and its top frame is the method that contains the `switch`. That is what the lab shows for a `Ledger` compiled against v1 of a sealed type and run against v2 [Lab: Q07OutputsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java). The symptoms here match the second case. A failure rate that is a fixed share of events, starting with a deploy that changed nothing but a library, points at one kind of event that did not exist before.

*Hypotheses, ranked.*
1. **A new permitted subtype in `events-api` 2.4.** Adding a permitted subclass is binary compatible, so every old class still links; the JLS calls it "migration incompatible" because old switches then meet a value they do not handle [Doc: JLS 25 §13.4.2.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-13.html#jls-13.4.2.1). This fits every symptom.
2. **A new enum constant** in an enum that `billing-rules` switches over exhaustively, for example a status inside the event. Same mechanism, with one difference worth knowing: a `switch` compiled with `--release 21` or later throws `MatchException`, and one compiled for Java 17 throws `IncompatibleClassChangeError` [Doc: JEP 433](https://openjdk.org/jeps/433) [Lab: Q07OutputsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java).
3. **An accessor that now throws.** If 2.4 changed a record's accessor to validate or compute its value, a record pattern in `billing-rules` would wrap the failure in `MatchException`. The missing "Caused by" makes this unlikely, but it is a one-line check.

*Evidence that confirms one.*
- The stack trace: no message, no cause, top frame in the `switch` method. That rules out hypothesis 3.
- The class files of both versions: `javap -v -cp events-api-2.4.jar PaymentEvent` prints a `PermittedSubclasses:` list. Compare it with 2.3's. In the lab's reproduction, v2's list ends with `PartialRefund`, which v1's does not have (observed with `javap` 25 on 2026-11-30).
- The failing events: log the event's class name in the error handler, or read a few failed events from the dead-letter queue. If they are all the new type, hypothesis 1 is confirmed. If they are the old types with a new enum value inside, it is hypothesis 2.
- The dependency graph: `mvn dependency:tree -Dincludes=<events-api groupId>` shows which version was resolved and which dependency brought it in (the lab runs the same goal for AssertJ, 2026-11-30). This also catches the variant where nobody upgraded the library on purpose and a transitive dependency did it.
- The release notes or diff of `events-api` 2.4, which should name the new kind.

*Fix.*
- **Mitigate.** If the security fix can wait, roll back to 2.3, which stops the failures immediately. If it cannot, keep 2.4 and route the failing kind to a parking queue: catch `MatchException` at the consumer boundary, log the event type, and do not acknowledge the event as processed. Failing loudly is better than a guess about how to settle money.
- **Repair.** Rebuild `billing-rules` against 2.4. The compiler now reports `compiler.err.not.exhaustive` at exactly the `switch` that needs the new case, which is how the lab's recompiled `Ledger` behaves [Lab: Q07OutputsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java). Decide what the new kind means for settlement, add the case, release `billing-rules`, upgrade the service, and replay the parked events.
- Do not "fix" it by adding `default -> 0` to the `switch`. The failure stops, and partial refunds are then settled as zero, silently, which is worse than an exception ([§5](#5-pattern-matching-for-switch-guards-dominance-null-and-exhaustiveness)).

*Prevention and what to monitor.*
- In the build of every library that switches over `PaymentEvent`, add a compatibility job that recompiles the library against the newest `events-api` (or against the version the services are about to use). Recompilation turns the run-time gap into a compile error, while the change is still in review.
- Version the API honestly: in a published library, a new permitted subtype or enum constant breaks consumers' exhaustive switches, so release it as a major version, or announce it before consumers upgrade.
- When a service upgrades a library that defines sealed types, upgrade or rebuild the other libraries in the service that switch over them in the same change, and test with one event of each kind.
- Monitor the count of `MatchException` and `IncompatibleClassChangeError` in the logs, alert on any non-zero rate, and track the size of the dead-letter queue per event type. Both exceptions mean the code met a kind it was not compiled for.

**Follow-ups an interviewer will ask.**
- *Why didn't the JVM reject the old `billing-rules` classes at load time?* Because nothing about them is invalid: they link to `PaymentEvent`, `Captured` and `Refunded`, which all still exist. The JVM checks that a class is a permitted subclass when it is loaded, but it never checks whether a `switch` covers the permitted list ([Q07.06](#q07-06)) [Doc: JLS 25 §13.4.2.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-13.html#jls-13.4.2.1).
- *Should `billing-rules` have used a `default` from the start, since the type belongs to another team?* That is the real design question. Without `default`, a new kind is a compile error at the next rebuild, and a `MatchException` until then. With a `default`, the code runs on, but takes whatever the `default` does for a kind nobody reviewed. For money, a `default` that throws a domain exception naming the unknown type, plus the compatibility build above, gives the clearest failure. Silently handling an unknown kind is the one option to avoid ([Q07.08](#q07-08)).
- *Would the module system or a newer JDK have caught it?* No. Neither the module system nor any JDK version re-checks old switches; only recompiling the code that contains the `switch` does.

**Trap to avoid.** Looking for the bug in `Ledger`'s code because the stack trace points there. The code is correct for the type it was compiled against; what changed is the type, and the fix starts with recompiling `billing-rules` against it.

</details>

<a id="q07-14"></a>
### Q07.14 · Concept · What each LTS step added to the language, 8 → 11 → 17 → 21 → 25, and why preview features stay out of production code

An interviewer asks: "Our services are on Java 17 and the platform team wants to go to 25. Walk me through what each LTS release added to the language since Java 8, and tell me why we should not just turn on preview features to get the newest syntax sooner."

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Counted by the first LTS release in which each feature is final: Java 11 added `var` for local variables and for lambda parameters. Java 17 added switch expressions, text blocks, records, pattern matching for `instanceof` and sealed classes. Java 21 added record patterns and pattern matching for `switch`. Java 25 added unnamed variables and patterns, module import declarations, statements before `super(…)` in constructors, and compact source files. Each feature was previewed first, usually in non-LTS releases, which is why a team that moves from LTS to LTS meets them in batches. Preview features stay out of production because a class that uses one runs only on the exact release that compiled it, and only with `--enable-preview`, and because the feature can still change or be withdrawn before it becomes final.

**Full explanation.**
- **The steps.** The lab compiles one snippet per feature with `javac` 25 and `--release 8`, `11`, `17`, `21` and `25`, and each snippet compiles from its LTS step on and fails before it [Lab: Q07OutputsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java). The final JEP and release of every row are in the map in [§1](#1-the-release-model-cadence-lts-and-preview-features):

| LTS step | Language features (final JEP, release) | What changes in everyday code |
|---|---|---|
| 8 → 11 | `var` ([JEP 286](https://openjdk.org/jeps/286), 10); `var` in lambda parameters ([JEP 323](https://openjdk.org/jeps/323), 11) | shorter local declarations, annotations on lambda parameters ([§2](#2-var-and-switch-expressions)) |
| 11 → 17 | switch expressions ([JEP 361](https://openjdk.org/jeps/361), 14); text blocks ([JEP 378](https://openjdk.org/jeps/378), 15); records ([JEP 395](https://openjdk.org/jeps/395), 16); `instanceof` patterns ([JEP 394](https://openjdk.org/jeps/394), 16); sealed classes ([JEP 409](https://openjdk.org/jeps/409), 17) | data carriers without boilerplate, closed hierarchies, casts folded into tests ([§2](#2-var-and-switch-expressions)–[§4](#4-pattern-matching-instanceof-record-patterns-and-unnamed-patterns)) |
| 17 → 21 | record patterns ([JEP 440](https://openjdk.org/jeps/440), 21); pattern matching for `switch` ([JEP 441](https://openjdk.org/jeps/441), 21) | exhaustive `switch` over sealed types and records, the data-oriented style of [Q07.08](#q07-08) ([§5](#5-pattern-matching-for-switch-guards-dominance-null-and-exhaustiveness)) |
| 21 → 25 | unnamed variables and patterns ([JEP 456](https://openjdk.org/jeps/456), 22); module imports ([JEP 511](https://openjdk.org/jeps/511), 25); compact source files ([JEP 512](https://openjdk.org/jeps/512), 25); flexible constructor bodies ([JEP 513](https://openjdk.org/jeps/513), 25) | `_` for unused names, shorter scripts, validation before `super(…)` ([§4](#4-pattern-matching-instanceof-record-patterns-and-unnamed-patterns), [§6](#6-java-25-language-additions-module-import-declarations), [01 §5](01-java-oop-fundamentals.md#5-constructors-and-initialization-order)) |

- **What the compiler says before the step.** For every feature after `var`, `javac` 25 rejects the snippet on an older `--release` with `compiler.err.feature.not.supported.in.source` (or its `.plural` form), and the message names the release that made the feature final: for an unnamed variable with `--release 11`, the arguments are "unnamed variables", 11 and 22 [Lab: Q07OutputsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java). Two old releases behave differently, because the new syntax reused a name that was once an ordinary identifier. With `--release 8`, `var n = 1;` fails with `compiler.err.cant.resolve.location`, because `javac` looks for a type called `var`. And `for (String _ : list)` compiles, with only `compiler.warn.underscore.as.identifier`, because in Java 8 `_` was still a variable name; its history is in [Q07.10](#q07-10).
- **The platform moved with the language.** Each step also brought library and JVM features that interviewers group with it: the module system and `HttpClient` on the way to 11 ([§7](#7-the-module-system-jpms), [§8](#8-httpclient-and-the-library-changes-worth-knowing)), sequenced collections and virtual threads in 21, stream gatherers and scoped values in 25. [§1](#1-the-release-model-cadence-lts-and-preview-features) lists them with their JEPs, and [§8](#8-httpclient-and-the-library-changes-worth-knowing) maps the library additions.
- **Why preview features stay out of production.** A preview feature is finished but impermanent, so it can still change or be withdrawn: string templates were previewed in 21 and 22 and removed in 23 [Doc: JEP 465](https://openjdk.org/jeps/465). A class that uses one gets class-file version `69.65535` on JDK 25, and the JVM refuses to load it on any other release, with or without the flag [Doc: JVMS 25 §4.1](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-4.html#jvms-4.1). Each JDK upgrade then becomes a code change, which defeats the point of an LTS: being able to take security updates and the next LTS without touching code. JEP 12's own advice is that code using preview features is not distributed [Doc: JEP 12](https://openjdk.org/jeps/12). The mechanism is [Q07.01](#q07-01) and [Q07.02](#q07-02); the incident it causes is [Q07.03](#q07-03).

**Code.** The approach: compile each feature's snippet with the release flag of every LTS and assert that it compiles exactly from its step on.

1. `LTS_FEATURES` pairs each snippet with the first LTS that accepts it (one row per feature in the table above).
2. The test compiles every snippet with `--release 8`, `11`, `17`, `21` and `25`.
3. From the step on, compilation must succeed; before it, the first error must be the "feature not supported" key, except for the two reused identifiers.

```java
// Excerpt of labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java
    @Test
    @DisplayName("Q07.14 · each feature compiles from its LTS step on, and older releases reject it")
    void q07_14_featuresByLtsStep() {
        for (LtsFeature feature : LTS_FEATURES) {
            for (int release : LTS_RELEASES) {
                var result = InMemoryCompiler.compile(feature.sources(), "--release", String.valueOf(release));
                String context = feature.name() + " with --release " + release;
                if (release >= feature.firstLts()) {
                    assertThat(result.success()).as(context).isTrue();
                } else if (feature.name().equals("unnamed variable") && release == 8) {
                    // In Java 8, _ is still an ordinary identifier: it compiles, with a warning.
                    assertThat(result.success()).as(context).isTrue();
                    assertThat(result.diagnostics())
                            .extracting(Diagnostic::getCode)
                            .contains("compiler.warn.underscore.as.identifier");
                } else if (feature.name().startsWith("var") && release == 8) {
                    // Before Java 10, var is an ordinary identifier, so javac looks for a type named var.
                    assertThat(result.errorCodes()).as(context).contains("compiler.err.cant.resolve.location");
                } else {
                    // Later errors can be parser follow-ups (compiler.err.expected); the first one names the feature.
                    assertThat(result.errorCodes())
                            .as(context)
                            .first()
                            .asString()
                            .startsWith("compiler.err.feature.not.supported.in.source");
                }
            }
        }
    }
```

**Follow-ups an interviewer will ask.**
- *Unnamed variables were in Java 21. Can we use them on 21?* Only as a preview: JEP 443 previewed them in 21, and `javac` with `--release 21` rejects them without `--enable-preview`, which the lab shows. They are final since 22, so for an LTS-only team they are a Java 25 feature [Doc: JEP 443](https://openjdk.org/jeps/443) [Doc: JEP 456](https://openjdk.org/jeps/456) [Lab: Q07OutputsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java).
- *Can we compile with JDK 25 but use Java 21 syntax while we still deploy to 17?* No. `--release 17` limits both the language and the API to Java 17, so record patterns and pattern `switch` are rejected [Lab: Q07OutputsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java). The language level and the oldest runtime move together ([01 §1](01-java-oop-fundamentals.md#1-how-java-runs)).
- *What is still not final in 25?* Primitive types in patterns [Preview in Java 25, JEP 507] [Doc: JEP 507](https://openjdk.org/jeps/507) and structured concurrency [Preview in Java 25, JEP 505] [Doc: JEP 505](https://openjdk.org/jeps/505) are previews, and the Vector API is an incubator module. This guide teaches none of them ([§1](#1-the-release-model-cadence-lts-and-preview-features)).
- *If we upgrade from 17 to 25, do we have to rewrite anything to use the new features?* No. Old code keeps compiling, and each feature can be adopted file by file. The upgrade work is in removed APIs, strong encapsulation and dependencies, which is [§10](#10-migration-paths-from-java-8-to-25) and [Q07.26](#q07-26).

**Trap to avoid.** Dating a feature by its first preview. "Records are Java 14" and "unnamed variables are Java 21" describe previews that production code cannot use; for planning an upgrade, the release that matters is the first LTS in which the feature is final.

</details>

<a id="q07-15"></a>
### Q07.15 · Difference · Output · `import module java.base;` vs `import java.util.*;`: what each imports, how ambiguities resolve, and where module imports belong

A colleague proposes a Java 25 style rule: "Replace every block of imports with `import module java.base;`, it is the same as a wildcard import, just bigger." The interviewer asks what is right and what is wrong in that sentence, and what each of these three sources compiles to (file 1 to file 3, in order; the lab compiles each text block as `Inventory.java`):

```java
// Excerpt of labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java
    private static final String MODULE_IMPORT_LOSES = """
            import module java.base;
            import java.awt.*;
            public class Inventory { List items; }
            """;
    private static final String ON_DEMAND_WINS = """
            import java.util.*;
            import module java.desktop;
            public class Inventory { List items; }
            """;
    private static final String TWO_ON_DEMAND = """
            import java.util.*;
            import java.awt.*;
            public class Inventory { List items; }
            """;
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** `import java.util.*;` brings in, on demand, the types of one package. `import module java.base;` brings in, on demand, every public top-level type of every package that `java.base` exports, plus the exports of the modules it `requires transitive`. Both are on-demand imports, so neither is an error until a clashing simple name is used. They are not equal in rank, though: an on-demand import shadows a module import, and a single-type import shadows both. In file 1, `List` is therefore `java.awt.List`, silently, because `import java.awt.*;` outranks the module import. In file 2 it is `java.util.List`, and file 3 does not compile (`compiler.err.ref.ambiguous`). Module imports belong in scripts, compact source files, tests and prototypes; long-lived production code is clearer with single-type imports.

**Full explanation.** Point by point, with the mechanism in [§6](#6-java-25-language-additions-module-import-declarations):
- **What each imports.** A type-import-on-demand imports the accessible types of one package. A single-module-import imports "all the public top level classes and interfaces" of the packages the module exports to the current module, and of the modules read through it, which in practice are its `requires transitive` dependencies [Doc: JLS 25 §7.5.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-7.html#jls-7.5.5). For `java.base` that is 58 packages on the lab's JDK 25.0.5.1 [Lab: ModuleImportSourcesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s06/ModuleImportSourcesTest.java). Nested types are not imported by either form: `Map.Entry` works, a bare `Entry` does not.
- **How clashes resolve.** JLS 25 §6.4.1 ranks the forms: a single-type import shadows the other forms; a type-import-on-demand or a static-import-on-demand shadows types from module imports; a module import shadows nothing [Doc: JLS 25 §6.4.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-6.html#jls-6.4.1). Two imports of the same rank that offer the same simple name are an error only where the name is used. The lab confirms all three variants above: `java.awt.List` for file 1, `java.util.List` for file 2, `compiler.err.ref.ambiguous` for file 3 [Lab: Q07OutputsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java). The first is the dangerous one: it compiles, and code that calls `items.add("x")` then calls `java.awt.List.add(String)`, a different method on a different type.
- **What the colleague got wrong.** "The same, just bigger" misses the ranking, and "bigger" is the problem: a module import puts dozens of packages' names in play, and a later JDK or library version can add an exported type that makes a name ambiguous in a file nobody edited ([§6](#6-java-25-language-additions-module-import-declarations), Failure modes). What they got right: the class file is the same either way, because imports only tell the compiler how to expand simple names, and the lab finds the class files byte-for-byte identical [Lab: ModuleImportSourcesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s06/ModuleImportSourcesTest.java).
- **Where module imports belong.** JEP 511 aims them at exploration, scripts and teaching, and names the ambiguity risk itself [Doc: JEP 511](https://openjdk.org/jeps/511). A compact source file imports `java.base` implicitly [Doc: JLS 25 §7.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-7.html#jls-7.3). They also need `--release 25`, so a library that still supports 21 cannot use them.

**Follow-ups an interviewer will ask.**
- *How do you fix the ambiguity when both `java.sql.Date` and `java.util.Date` come in?* Add one single-type import, `import java.sql.Date;`, which shadows both module imports. Reordering the lines does nothing, because the kind of declaration decides, not its position ([§6](#6-java-25-language-additions-module-import-declarations), `SqlDates`).
- *Can class-path code use `import module`?* Yes, for any module the unnamed module reads. `import module java.se;` fails from the class path with `compiler.err.import.module.does.not.read.unnamed`, because `java.se` is not one of the root modules resolved for class-path code [Lab: ModuleImportRulesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s06/ModuleImportRulesTest.java).
- *Does `import module java.sql;` give me `List`?* No: `java.sql` requires `java.base` but not transitively, so only `java.sql`, `javax.sql`, and the exports of `java.xml`, `java.logging` and `java.transaction.xa` come in ([§6](#6-java-25-language-additions-module-import-declarations)).

**Trap to avoid.** Assuming that a name brought in by `import module java.base;` wins because `java.base` is "the" standard module. A module import has the lowest rank, so any wildcard import that offers the same simple name takes over, without a compile error.

</details>

<a id="q07-16"></a>
### Q07.16 · Concept · `module-info.java`: `requires`, `requires transitive`, `exports`, `opens`, `uses` and `provides`, and what strong encapsulation means

The interviewer puts a module declaration on the screen and asks you to explain each line, say which ones affect compilation, which ones affect only run time, and what "strongly encapsulated" means for the packages the declaration does not mention.

```java
// Excerpt of labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java
    // Q07.16: one module declaration that uses all six directives; pay.json stands in for a JSON mapper.
    private static final String PAY_CORE_MODULE = """
            module pay.core {
                requires transitive pay.money;
                requires java.net.http;
                exports pay.core.api;
                exports pay.core.spi;
                opens pay.core.model to pay.json;
                uses pay.core.spi.FeeRule;
                provides pay.core.spi.FeeRule with pay.core.internal.FlatFee;
            }
            """;
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** `requires` says which modules this one reads; without it, even an exported type of another module is invisible. `requires transitive` also makes every reader of `pay.core` read `pay.money`, which is needed because `Money` appears in `pay.core`'s API. `exports` makes the public types of a package, and their public and protected members, accessible to other modules at compile time and at run time. `opens` allows deep reflection (`setAccessible` on private members) at run time only, here only for `pay.json`. `uses` declares that the module looks up a service with `ServiceLoader`, and `provides … with` registers an implementation, even from a package nobody can see. Every package that is neither exported nor opened, here `pay.core.internal`, is strongly encapsulated: no other module can reach it, not even through reflection, unless the application is launched with options such as `--add-opens`.

**Full explanation.** Each directive and what it does, with the full mechanism in [§7](#7-the-module-system-jpms):
- **`requires` and `requires transitive`.** They build the readability graph during resolution, which happens once, at start-up, and fails fast if a module is missing [Doc: JEP 261](https://openjdk.org/jeps/261). Every module reads `java.base` without saying so [Doc: JLS 25 §7.7.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-7.html#jls-7.7.1). The compiled descriptor records that dependence with the `MANDATED` modifier, `pay.money` with `TRANSITIVE`, and `java.net.http` with none [Lab: Q07OutputsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java). `javap -v` on the same `module-info.class` prints `ACC_MANDATED` and `ACC_TRANSITIVE` next to those names (observed with `javap` 25 on 2026-12-01). `requires static`, not used here, is "needed to compile, optional at run time" ([§7](#7-the-module-system-jpms)).
- **`exports`.** The only way other modules can compile against a package, and the JVM checks it again when it links code: a class compiled against an exported package fails with `IllegalAccessError` if a later version stops exporting it [Lab: ModuleAccessTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s07/ModuleAccessTest.java). `exports p to m` limits it to named friend modules.
- **`opens`.** A run-time-only permission for reflection, including private members; an opened but unexported package cannot be compiled against ([Q07.17](#q07-17) works through it). `opens pay.core.model to pay.json` gives that to one module only; `open module` would open every package to everyone.
- **`uses` and `provides`.** They replace `META-INF/services` files for modules. In the lab, `Payments.fee()` finds `FlatFee` through `ServiceLoader` although `pay.core.internal` is not exported, and returns `Money[cents=30]` [Lab: Q07OutputsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java). A module that calls `ServiceLoader.load` without `uses` gets a `ServiceConfigurationError` [Lab: ModuleGraphTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s07/ModuleGraphTest.java).
- **Strong encapsulation.** For a package that is neither exported nor opened, the compiler rejects references, the JVM rejects linked calls, and reflection throws `IllegalAccessException` or `InaccessibleObjectException` [Doc: JLS 25 §7.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-7.html#jls-7.7). The JDK applies the same rule to its own internal packages, by default since Java 16 and with no switch to turn it off since Java 17 [Doc: JEP 403](https://openjdk.org/jeps/403). The only ways around it are launcher options (`--add-opens`, `--add-exports`) or the `Add-Opens` and `Add-Exports` attributes of an executable JAR's manifest ([§7](#7-the-module-system-jpms)).
- **Compile time versus run time.** `requires`, `exports` and `uses` matter to both. `opens` and `provides` matter only at run time, although `javac` still reads them: it warns about an `opens` of a package it cannot find (`compiler.warn.package.empty.or.not.found`) and rejects a `provides … with` class that does not exist (`compiler.err.cant.resolve.location`) (both observed with `javac` 25 on 2026-12-01).

**Code.** The approach: compile the declaration above with two small neighbor modules and read back what the compiler wrote into `module-info.class`.

1. `pay.money` exports `Money`; `pay.json` is an empty module that only exists to be the target of the qualified `opens`.
2. `pay.core` holds the four packages; `Payments.fee()` looks the service up in its own layer, because the one-argument `ServiceLoader.load` searches from the context class loader ([§7](#7-the-module-system-jpms)).
3. The test reads the descriptor with `ModuleDescriptor.read`, then loads the modules in a layer resolved with service binding and calls `Payments.fee()`.

The lab asserts three `requires` (`java.base` `MANDATED`, `pay.money` `TRANSITIVE`, `java.net.http` plain), the two exports, `pay.core.model to [pay.json]`, `uses pay.core.spi.FeeRule`, `pay.core.spi.FeeRule with [pay.core.internal.FlatFee]`, four packages, and `Money[cents=30]` from the call [Lab: Q07OutputsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java).

**Follow-ups an interviewer will ask.**
- *Why `requires transitive pay.money` and not a plain `requires`?* Because `Payments.fee()` returns `Money`. With a plain `requires`, a module that requires only `pay.core` could call `fee()` but not name the type it returns, and fails with `compiler.err.package.not.visible`; [§7](#7-the-module-system-jpms)'s `shop` modules show it.
- *Does a module need `requires java.net.http` to use `HttpClient`?* A named module does. A class-path application does not, because class-path code gets every system module with an unqualified export as a root ([§8](#8-httpclient-and-the-library-changes-worth-knowing)).
- *Is a `public` class in a non-exported package useful at all?* Yes, inside the module, and as a service provider: `FlatFee` is public so that `ServiceLoader` can instantiate it, and no other module can see it.

**Trap to avoid.** Treating `exports` as "everything in the package is now reachable". It grants access to public types and their public and protected members only; reflection on private members still needs `opens`, which is exactly the error frameworks report.

</details>

<a id="q07-17"></a>
### Q07.17 · Difference · Output · `exports` vs `opens`: why a framework's reflection fails with `InaccessibleObjectException`, and what `--add-opens` changes

A module `catalog` holds three public classes, each with a public no-argument constructor: `catalog.api.Product` (private `int priceCents = 1999`, public `name()` returning `"lamp"`), `catalog.model.Draft` (private `String note = "todo"`, public `title()` returning `"draft"`) and `catalog.internal.PriceTable` (private `double vat = 0.19`, public static `region()` returning `"EU"`). Its declaration:

```java
module catalog {
    exports catalog.api;
    opens catalog.model;
}
```

A class on the class path plays the part of a reflection-based framework. `callMethod` calls a public method with `getMethod(…).invoke(…)`; `readField` calls `setAccessible(true)` on a private field and reads it. Each prints the result, or the exception's simple name and message (with the unnamed module's hash removed):

```java
// Excerpt of labs/java-language/src/main/java/dev/interview/javalanguage/m07/outputs/Q07_17.java
    public static void main(String[] args) {
        System.out.println(callMethod("catalog.api.Product", "name"));
        System.out.println(readField("catalog.api.Product", "priceCents"));
        System.out.println(callMethod("catalog.model.Draft", "title"));
        System.out.println(readField("catalog.model.Draft", "note"));
        System.out.println(callMethod("catalog.internal.PriceTable", "region"));
        System.out.println(readField("catalog.internal.PriceTable", "vat"));
    }
```

What does it print in each of these three launches? (`Q07_17` stands for its full name, `dev.interview.javalanguage.m07.outputs.Q07_17`; `mods` holds the compiled module and `probe` the class.)

```bash
java -p mods --add-modules catalog -cp probe Q07_17                                                         # 1
java -p mods --add-modules catalog --add-opens catalog/catalog.internal=ALL-UNNAMED -cp probe Q07_17        # 2
java -cp mods/catalog:probe Q07_17                                                                          # 3: the same compiled module, on the class path
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Launch 1 prints:

```text
Product.name() -> lamp
Product.priceCents -> InaccessibleObjectException: Unable to make field private int catalog.api.Product.priceCents accessible: module catalog does not "opens catalog.api" to unnamed module
Draft.title() -> draft
Draft.note -> todo
PriceTable.region() -> IllegalAccessException: class dev.interview.javalanguage.m07.outputs.Q07_17 cannot access class catalog.internal.PriceTable (in module catalog) because module catalog does not export catalog.internal to unnamed module
PriceTable.vat -> InaccessibleObjectException: Unable to make field private double catalog.internal.PriceTable.vat accessible: module catalog does not "opens catalog.internal" to unnamed module
```

Launch 2 prints the same first four lines, then `PriceTable.region() -> EU` and `PriceTable.vat -> 0.19`. Launch 3 prints every value: `lamp`, `1999`, `draft`, `todo`, `EU`, `0.19`. The reasoning: `exports` gives access to public members only, so the private field of an exported class is refused; `opens` gives deep reflection, and at run time an open package also counts as exported, so both lines for `Draft` work; `--add-opens` opens exactly one package, so only the `PriceTable` lines change; and on the class path the directory is not a module at all, so there is nothing to enforce.

**Full explanation.** Line by line, with the rules in [§7](#7-the-module-system-jpms):
- **`Product.name()`.** `catalog.api` is exported, `Product` and `name()` are public: plain reflection behaves like a compiled call, and both are allowed [Doc: JLS 25 §7.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-7.html#jls-7.7).
- **`Product.priceCents`.** `setAccessible(true)` on another module's member succeeds only if the package is open to the caller, or if the member is public in a public class of a package exported to the caller [Doc: Java 25 API, AccessibleObject.setAccessible](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/reflect/AccessibleObject.html#setAccessible(boolean)). The field is private and the package is only exported, so `setAccessible` throws `InaccessibleObjectException`, an unchecked exception. This is the line a JSON mapper or an ORM hits when it reads fields of a class inside a module.
- **`Draft.title()` and `Draft.note`.** `opens catalog.model;` opens the package to every module, which allows `setAccessible` on the private field. At run time an open package also counts as exported, so the public method works too, although the declaration has no `exports` for it [Doc: Java 25 API, Module.isExported](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Module.html#isExported(java.lang.String,java.lang.Module)). At compile time it does not: code in another module cannot name `Draft` ([§7](#7-the-module-system-jpms), `ModuleReflectionTest`).
- **`PriceTable.region()` and `PriceTable.vat`.** `catalog.internal` is neither exported nor opened. The two lines fail with two different exceptions, which is worth knowing when you read a stack trace: `Method.invoke` checks access and throws the checked `IllegalAccessException` ("does not export"), while `setAccessible` throws `InaccessibleObjectException` ("does not "opens"").
- **Launch 2.** `--add-opens catalog/catalog.internal=ALL-UNNAMED` makes the launcher open that one package to all class-path code, as if the declaration had a qualified `opens` for it [Doc: java man page, JDK 25](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html). Both `PriceTable` lines now work, and the `Product.priceCents` line still fails, because `catalog.api` was not named.
- **Launch 3.** On the class path, `module-info.class` is not used, and every class is in the unnamed module, which exports and opens all its packages, so all six lines succeed. The same compiled directory is a module or not depending only on which path it is put on.

The lab compiles `catalog` with `javac` 25, runs the three launches in child JVMs and asserts every line [Lab: Q07OutputsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java).

**Follow-ups an interviewer will ask.**
- *Would `--add-exports catalog/catalog.internal=ALL-UNNAMED` have fixed both `PriceTable` lines?* Only the method call. An export grants access to public members; `setAccessible` on the private `vat` still needs the package open, by the `setAccessible` rule above [Doc: Java 25 API, AccessibleObject.setAccessible](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/reflect/AccessibleObject.html#setAccessible(boolean)).
- *The framework is on the class path. Would `opens catalog.model to some.framework;` work for it?* No. A qualified `opens` names modules, and class-path code is in the unnamed module, which has no name to list; the lab's `shop` example shows class-path code refused by a qualified `opens` ([§7](#7-the-module-system-jpms)). Use an unqualified `opens`, or put the framework on the module path and name its module.
- *Why does a typical Spring Boot service never see this error for its own classes?* Its classes and its libraries all run on the class path, in unnamed modules, so everything is open to everything; only the JDK's own packages are strongly encapsulated against it ([§7](#7-the-module-system-jpms), Framework vs language). The 11 → 17 upgrade incident about JDK packages is [Q07.25](#q07-25).
- *How does a library avoid crashing on this?* It calls `trySetAccessible()`, which returns `false` instead of throwing, and falls back to public accessors ([§7](#7-the-module-system-jpms)).

**Trap to avoid.** Reading `InaccessibleObjectException` as "the field is private". Private fields were always reachable with `setAccessible` on the class path; the exception is about the package not being open to the caller's module, and its message names the exact `opens` that is missing.

</details>

<a id="q07-18"></a>
### Q07.18 · Trade-off · Output · Classpath vs module path in practice: the unnamed module, automatic modules, split packages, and why most Spring Boot services stay on the classpath

<!-- ledger: core-java-240-06-07 (secondary; primary in 08) -->

The interviewer asks two things. First, the basics: "What is the class path and how do you set it?" Then the design question: "We have a Spring Boot service with about 150 dependencies. A teammate wants to move it to the module path 'because the module system is the modern way'. What do we gain, what does it cost, and what would you recommend?" To make it concrete, two JARs both contain `shared.util.Version`, whose `id()` returns `utils-1` in `legacy-utils-1.0.jar` and `utils-2` in `shared-utils-2.0.jar`, and a small class `Q07_18` prints which copy the JVM loaded:

```java
// Excerpt of labs/java-language/src/main/java/dev/interview/javalanguage/m07/outputs/Q07_18.java
    public static void main(String[] args) throws ReflectiveOperationException {
        Class<?> version = Class.forName("shared.util.Version");
        Module module = version.getModule();
        String origin = module.isNamed() ? "module " + module.getName() : "the unnamed module";
        System.out.println(version.getMethod("id").invoke(null) + " from " + origin);
    }
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** The class path is the list of directories and JAR files where the application class loader looks for classes, set with `-cp` (or `--class-path`, or the `CLASSPATH` variable), separated by `:` on Linux and macOS and `;` on Windows. Everything on it lands in one unnamed module: no declared dependencies, no encapsulation, and when two JARs contain the same class, the first one on the path wins without a warning. The module path holds modules: explicit ones with a `module-info.class`, and plain JARs turned into automatic modules. There the JVM checks the dependency graph at start-up, refuses a package that is in two modules, and enforces exports and opens. For the 150-dependency service, the gains (reliable configuration, enforced boundaries, small `jlink` images) rarely pay for the costs (libraries that are not proper modules, an `opens` for every package a framework reflects on, and a build and launcher that expect the class path). I would keep it on the class path and get the main benefits another way: a dependency-convergence check in the build, architecture tests for package boundaries, and `jdeps` plus `jlink` for a smaller runtime if image size matters.

**Full explanation.**

*The class path, precisely.* The `java` man page defines `--class-path`, `-classpath` or `-cp` as "a list of directories, JAR files, and ZIP archives to search for class files"; on Windows "semicolons (;) separate entities in this list; on other platforms it is a colon (:)". The option overrides the `CLASSPATH` environment variable, and without either, the class path is the current directory. An entry `lib/*` stands for every `.jar` file in `lib`, "except that the order of JAR files is unspecified" [Doc: java man page, JDK 25](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html). A directory entry is the root of a package tree: `com/acme/Main.class` must be found as `<entry>/com/acme/Main.class`. Code reads the separator from `File.pathSeparator`, which is how the lab builds its paths.

*What the lab shows for the two JARs* [Lab: Q07OutputsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java):

| Launch | Output |
|---|---|
| `-cp legacy-utils-1.0.jar:shared-utils-2.0.jar:probe` | `utils-1 from the unnamed module` |
| `-cp shared-utils-2.0.jar:legacy-utils-1.0.jar:probe` | `utils-2 from the unnamed module` |
| `-p legacy-utils-1.0.jar:shared-utils-2.0.jar --add-modules ALL-MODULE-PATH -cp probe` | exit code 1: `Error occurred during initialization of boot layer`, then `java.lang.module.ResolutionException: Module shared.utils contains package shared.util, module legacy.utils exports package shared.util to shared.utils` (the two module names can come in either order) |
| `-p legacy-utils-1.0.jar --add-modules legacy.utils -cp probe:shared-utils-2.0.jar` | `utils-1 from module legacy.utils` |

The first two rows are the class path's weakness: the winner is decided by order, and with a `lib/*` entry the order is unspecified. The third row is the module path's strength: the two JARs became the automatic modules `legacy.utils` and `shared.utils` (names derived from the file names, [§7](#7-the-module-system-jpms)), and the split package stopped the JVM before `main`. The fourth row is JEP 261's rule that "if a package is defined in both a named module and on the class path then the package on the class path will be ignored" [Doc: JEP 261](https://openjdk.org/jeps/261).

*The trade-off.*

| Concern | Class path | Module path |
|---|---|---|
| Missing dependency | `NoClassDefFoundError` the first time a code path needs it | `FindException` at start-up |
| Same package in two JARs | first JAR on the path wins, silently | start-up fails (`ResolutionException` or `LayerInstantiationException`) |
| Boundaries between packages | none at run time: every `public` type is reachable | only exported packages are reachable, checked by `javac` and the JVM |
| Framework reflection on your classes | always allowed | needs `opens` for each package, or `open module` |
| Libraries without `module-info` | work as is | become automatic modules with names derived from the file name unless the library publishes `Automatic-Module-Name` |
| Custom runtime image | `jdeps --print-module-deps` plus `jlink` still works for the JDK part | `jlink` can link the application's modules too |

The rows come from [§7](#7-the-module-system-jpms), where each is shown in the lab (`ModuleAccessTest`, `ModuleGraphTest`, `ModuleReflectionTest`, `ShopModulesTest`).

*Why most Spring Boot services stay on the class path.* A Boot executable JAR is started by Boot's own launcher, which puts `BOOT-INF/classes` and every JAR in `BOOT-INF/lib` behind one class loader, so the application and its libraries are class-path code in an unnamed module ([§7](#7-the-module-system-jpms), Framework vs language). Spring, Hibernate and Jackson then reflect on the application's classes without any `opens`. Moving to the module path means a `module-info.java` that opens each package those frameworks touch, a fix or an `Automatic-Module-Name` for each dependency that is not a module, and a launch command that uses `--module-path` instead of the packaging the team already has. What the move buys can mostly be had cheaper: the duplicate-class problem is caught in the build (a dependency-convergence or duplicate-class check, [48](48-build-maven-and-gradle.md)), package boundaries inside the service are enforced by architecture tests ([52](52-ddd-and-clean-architecture.md)), and a smaller runtime comes from `jdeps` and `jlink` over the JDK modules ([49](49-containers-kubernetes-and-aws.md)). The module path pays off for libraries and platforms whose API boundary is the product: a library that publishes a module, a plugin host ([Exercise 07.3](#ex07-3)), or a team that wants the JVM itself to enforce boundaries between teams' code.

**Follow-ups an interviewer will ask.**
- *What does `lib/*` include?* Every file in `lib` whose name ends in `.jar` or `.JAR`, hidden ones included, and nothing else; the launcher expands it before the JVM starts, in an unspecified order [Doc: java man page, JDK 25](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html).
- *Can a service mix both paths?* Yes, as the last row shows: modules on the module path, everything else on the class path. Class-path code reads every module, but named modules cannot read the unnamed module, so modular code cannot call into class-path JARs; automatic modules can, which is why they are the bridge ([§7](#7-the-module-system-jpms)).
- *How do you find a split package before the JVM does?* `jdeps` prints, for each JAR, the packages it contains and what they depend on [Doc: jdeps man page, JDK 25](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jdeps.html); run over the two JARs above, it lists `shared.util` under both, which is the split (observed with `jdeps` 25 on 2026-12-01). In a class-path build, a duplicate-class check over the resolved dependencies finds the same thing on every build.
- *Where do class loaders come into this?* The class path is searched by the application class loader, and which loader defines which class, and why the same class name can exist twice in one JVM, is [08](08-jvm-memory-and-class-loading.md).

**Trap to avoid.** Calling the module path "the modern way" and the class path "legacy". Both are fully supported in Java 25; the choice is a trade-off between enforced structure and the friction of declaring it, and for a framework-heavy service the class path is usually the right answer.

</details>

<a id="q07-19"></a>
### Q07.19 · Concept · `HttpClient`: synchronous and asynchronous calls, HTTP/2, timeouts and redirects, and why it replaced `HttpURLConnection`

An interviewer asks: "How do you call another service over HTTP with plain Java, no Spring? Explain `send` against `sendAsync`, which HTTP version you get, which timeouts exist and what their defaults are, what happens on a redirect, and why `HttpURLConnection` was not good enough."

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Since Java 11 the JDK has `java.net.http.HttpClient`. You build one immutable client per application, with its connect timeout, redirect policy, preferred HTTP version and executor, and build an immutable `HttpRequest` per call, with its own `timeout`. `send` blocks the calling thread until the response arrives; `sendAsync` returns a `CompletableFuture` at once. A 404 or 500 is a normal response; only I/O failures throw. By default the client tries HTTP/2 and falls back to HTTP/1.1, follows no redirects, and has no timeout of either kind, so a request without `timeout(...)` can wait forever. It replaced `HttpURLConnection` because that API is blocking only, HTTP/1.1 only, configured per connection object, and was designed for many long-dead protocols.

**Full explanation.** Each point, with the mechanism and its lab test in [§8](#8-httpclient-and-the-library-changes-worth-knowing):
- **Client and request.** "Once built, an `HttpClient` is immutable, and can be used to send multiple requests", and it "typically manages its own pools of connections" [Doc: Java 25 API, HttpClient](https://docs.oracle.com/en/java/javase/25/docs/api/java.net.http/java/net/http/HttpClient.html). One client per application, or per partner with different settings, is the rule; a client per request reuses no connection and starts a selector thread each time [Lab: HttpClientLifecycleTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s08/HttpClientLifecycleTest.java). A `BodyHandler` decides what the body becomes (`ofString()`, `ofFile(path)`, `discarding()` …).
- **`send` against `sendAsync`.** `send` blocks and throws `IOException`; `sendAsync` returns immediately, and its future completes exceptionally with the same exception, so `join()` throws a `CompletionException` that wraps it [Lab: HttpClientBasicsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s08/HttpClientBasicsTest.java). Asynchronous work and dependent stages run on the client's executor, a cached thread pool by default. Composition of the futures is [13 §8](13-concurrency-executors-and-completablefuture.md#8-completablefuture-building-and-composing-asynchronous-results)'s topic.
- **HTTP/2.** A client built without `version(...)` prefers HTTP/2: each request "will attempt to upgrade to HTTP/2", and falls back to HTTP/1.1 if the upgrade fails [Doc: Java 25 API, HttpClient.Builder](https://docs.oracle.com/en/java/javase/25/docs/api/java.net.http/java/net/http/HttpClient.Builder.html). Against the lab's HTTP/1.1 server, a default client sends `Upgrade: h2c` and gets `HTTP_1_1` back [Lab: HttpClientBasicsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s08/HttpClientBasicsTest.java). Check `response.version()` before crediting HTTP/2 with anything.
- **Two timeouts.** `connectTimeout` (client) bounds only opening a new connection, throws `HttpConnectTimeoutException`, and has no effect when a pooled connection is reused. `timeout` (request) bounds the wait for the response and throws `HttpTimeoutException`; not setting it is "the same as setting an infinite Duration, i.e. block forever" [Doc: Java 25 API, HttpRequest.Builder](https://docs.oracle.com/en/java/javase/25/docs/api/java.net.http/java/net/http/HttpRequest.Builder.html). There is no client-wide request timeout [Lab: HttpClientTimeoutTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s08/HttpClientTimeoutTest.java). [Q07.20](#q07-20) is what forgetting it does in production.
- **Redirects.** The default policy is `NEVER`: a 302 comes back as a 302. `NORMAL` follows redirects except from HTTPS to HTTP, and `ALWAYS` follows all of them [Doc: Java 25 API, HttpClient](https://docs.oracle.com/en/java/javase/25/docs/api/java.net.http/java/net/http/HttpClient.html). `HttpURLConnection` follows redirects by default, so migrated code can suddenly see 3xx responses [Lab: HttpClientBasicsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s08/HttpClientBasicsTest.java).
- **Why it replaced `HttpURLConnection`.** JEP 110 lists the old API's problems: designed for protocols "nearly all of which are now defunct", predating HTTP/1.1, "hard to use, with many undocumented behaviors", and blocking only, one thread per request/response [Doc: JEP 110](https://openjdk.org/jeps/110). Each `HttpURLConnection` serves one request, and both of its timeouts start at 0, meaning infinite [Doc: Java 25 API, URLConnection](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/net/URLConnection.html). The new client was incubated in Java 9 and standardized in Java 11 [Final since Java 11, JEP 321](https://openjdk.org/jeps/321); since Java 21 it is `AutoCloseable`.

**Code.** The approach: keep every rule above in one place, so no call site can get it wrong. This is the request helper and the asynchronous path of [§8](#8-httpclient-and-the-library-changes-worth-knowing)'s `PartnerStatusClient`.

1. Build every request in one helper that always sets the per-request timeout.
2. Start the call with `sendAsync`, map the response to a value, and turn any failure into a value with `exceptionally`, so one failed partner cannot fail the whole batch.

```java
// Excerpt of labs/java-language/src/main/java/dev/interview/javalanguage/m07/s08/PartnerStatusClient.java
    private CompletableFuture<StatusProbe> fetchAsync(URI uri) {
        return client.sendAsync(request(uri), BodyHandlers.ofString())
                .thenApply(response -> answered(uri, response))
                .exceptionally(error -> failed(uri, error));
    }

    private HttpRequest request(URI uri) {
        return HttpRequest.newBuilder(uri).timeout(requestTimeout).GET().build();
    }
```

In the lab, `fetchAll` over `/status`, a handler that never answers, `/missing` and a closed port returns `Answered(200)`, `Failed(HttpTimeoutException)`, `Answered(404)` and `Failed(ConnectException)`, in input order [Lab: PartnerStatusClientTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s08/PartnerStatusClientTest.java).

**Follow-ups an interviewer will ask.**
- *Does `sendAsync` need a thread per request?* No. The client multiplexes its connections on one selector thread and runs dependent stages on its executor [Src: JDK 25, HttpClientImpl](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.net.http/share/classes/jdk/internal/net/http/HttpClientImpl.java). With virtual threads ([14](14-concurrency-virtual-threads.md)), the blocking `send` becomes cheap too, which is often the simpler code.
- *How do you tell a connect timeout from a response timeout in a `catch`?* `HttpConnectTimeoutException` extends `HttpTimeoutException`, so catch the subclass first; the other order does not compile (`compiler.err.except.already.caught`) [Lab: HttpClientTimeoutTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s08/HttpClientTimeoutTest.java).
- *Does Spring's `RestClient` use it?* It can: `JdkClientHttpRequestFactory` is based on it, and `RestClient.builder()` falls back to it when Apache HttpClient 5, Jetty and Reactor Netty are all absent. Its no-argument constructor applies no read timeout until `setReadTimeout` is called ([§8](#8-httpclient-and-the-library-changes-worth-knowing), Framework vs language).
- *Should you close the client?* For a client that lives as long as the application, no; it is released when unreachable and idle. For a short-lived one, yes: `try (var client = HttpClient.newHttpClient())` since Java 21, where `close()` waits for requests in flight to finish [Lab: HttpClientLifecycleTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s08/HttpClientLifecycleTest.java).

**Trap to avoid.** "I set `connectTimeout`, so my calls are bounded." The connect timeout covers only opening a new connection; a server that accepts the connection and never answers is bounded only by the request's own `timeout`.

</details>

<a id="q07-20"></a>
### Q07.20 · Production scenario · After the move to `HttpClient`, a status poller stops making progress and logs nothing

*As the interviewer frames it:* "Our integration service polls the status endpoints of twelve partners every 30 seconds and publishes the results to an operations dashboard. Last sprint we replaced the old `HttpURLConnection` code with `java.net.http.HttpClient`: one shared client built with `connectTimeout(Duration.ofSeconds(2))`, and a `ScheduledExecutorService` that runs one task every 30 seconds with `scheduleAtFixedRate`. The task loops over the partners and calls `client.send(...)` for each. This morning the dashboard showed every partner's status frozen since 03:14. There are no errors in the logs, CPU is idle, the service's own health check is green, and restarting the pod fixed it. What happened, how do you prove it, and how do you make sure it does not come back?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Most likely one partner accepted a connection at 03:14 and never answered. The migration dropped the old read timeout: `HttpClient` has no client-wide request timeout, `connectTimeout` covers only opening the connection, and a request without `timeout(...)` waits forever. So the poller's thread is still inside `send` for that partner. Because a fixed-rate task never runs concurrently with itself, no later run starts, and all twelve partners freeze, with nothing logged because nothing failed. A thread dump proves it: one scheduler thread `WAITING` under `HttpClientImpl.send`. The second suspect is an unchecked exception in the task, which silently cancels every later run; the thread dump tells the two apart. The fix is a timeout on every request, one partner's call unable to block the others, and a catch-all inside the periodic task. Prevent it with a request helper that always sets a timeout, a test against a server that never answers, and an alert on the age of the last successful poll.

**Full explanation.**

*What the symptoms tell you.* Frozen output with no errors, idle CPU and a green health check means the work is not failing, it is not running. A restart that fixes it means the stuck state lives in memory: a thread, a lock or a cancelled schedule. Everything stopping at once, not one partner at a time, points at the scheduling shape: one task serves all twelve partners, so whatever stops that task stops the dashboard.

*Hypotheses, ranked.*
1. **A call blocked in `send` with no request timeout.** The `HttpURLConnection` code had a read timeout; the migration moved the connect timeout to the client builder, and nothing replaced the read timeout, because the client has no such setting. Without `HttpRequest.Builder.timeout`, the call "block[s] forever" [Doc: Java 25 API, HttpRequest.Builder](https://docs.oracle.com/en/java/javase/25/docs/api/java.net.http/java/net/http/HttpRequest.Builder.html), and the connect timeout "has no effect" once a connection exists [Doc: Java 25 API, HttpClient.Builder](https://docs.oracle.com/en/java/javase/25/docs/api/java.net.http/java/net/http/HttpClient.Builder.html). Then `scheduleAtFixedRate` does the rest: "if any execution of this task takes longer than its period, then subsequent executions may start late, but will not concurrently execute" [Src: JDK 25, java.util.concurrent.ScheduledExecutorService](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ScheduledExecutorService.java). An execution that never ends means no next execution, however many threads the pool has. The lab reproduces it with a pool of four threads and a handler that never answers: one run, its thread `WAITING` under `HttpClientImpl.send`, and still one run 300 ms later [Lab: Q07OutputsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java).
2. **An exception escaped the periodic task.** The same Javadoc says that if "an execution of the task throws an exception", "subsequent executions are suppressed", and the exception is only visible through `get()` on the returned future. Nobody calls `get()` on a periodic task's future, so nothing is logged. A body the parser did not expect, or a `NullPointerException` on a missing field, is enough. The lab shows one run, then `isDone()` is `true` and `get()` throws `ExecutionException` with the task's exception as its cause [Lab: Q07OutputsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java). It matches every symptom too, which is why the evidence has to separate them.
3. **The executor was shut down**, for example by a component that closed a shared executor on a configuration refresh. Less likely, because nobody changed that code, but it produces the same silence.

*Evidence that separates them.*
- **A thread dump** (`jcmd <pid> Thread.print`, or `jstack <pid>`, both checked on JDK 25 on 2026-12-01) taken before the restart. For hypothesis 1, one scheduler thread is `WAITING` with `CompletableFuture.get` called from `jdk.internal.net.http.HttpClientImpl.send`, called from the poller's task; that is the stack the lab's reproduction shows (observed with JDK 25.0.5.1 on 2026-12-01). For hypotheses 2 and 3 no thread is in `send`: the pool's threads are idle, or gone.
- **The partner.** The last partner whose result was published before 03:14 tells you which one the loop was calling next. On that partner's side, or in its load balancer's logs, look for a connection that was accepted and never answered.
- **The schedule's future.** If the service exposes it (an actuator endpoint, a debug log at start-up), `isDone()` is `true` only for hypotheses 2 and 3, and `get()` returns the exception for hypothesis 2.
- **Metrics, if they exist.** Requests in flight per partner stuck at 1 while completed requests drop to 0 is hypothesis 1 ([44](44-observability-logging-metrics-slos.md)).

*Fix.*
- **Now:** the restart already cleared the stuck thread; take a thread dump the next time before restarting.
- **The timeout:** set `timeout(...)` on every `HttpRequest`, through one helper that builds all requests, as `PartnerStatusClient.request` does in [§8](#8-httpclient-and-the-library-changes-worth-knowing). In the lab, the same poller with a 100 ms request timeout keeps running, and every call to the silent handler ends in `HttpTimeoutException` [Lab: Q07OutputsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java).
- **Isolation:** do not let one partner's call hold up the other eleven. Either schedule one task per partner, or call all twelve with `sendAsync` and a timeout each, and map each failure to a value, as `PartnerStatusClient.fetchAll` does ([Q07.19](#q07-19)). Cap concurrent calls per partner so a slow one cannot exhaust connections ([42](42-resilience-patterns.md)).
- **The periodic task:** catch `RuntimeException` inside the task body, log it with the partner's name, and return, so one bad response cannot cancel the schedule. Consider `scheduleWithFixedDelay`, which waits a full period after each run instead of catching up: with `scheduleAtFixedRate`, a run that was blocked for a long time is followed by the missed runs back to back (observed on JDK 25 on 2026-12-01: about 30 runs within half a second of a release, with a 50 ms period), which hits a partner that has just recovered with a burst.

*Prevention and what to monitor.*
- A code rule, enforced in review or by a static check, that no `HttpRequest` is built outside the helper, and the same for every other outbound client (database, message broker): a timeout on every outbound call ([42](42-resilience-patterns.md)).
- A test that points the poller at a server that accepts connections and never answers, and asserts that the next poll still happens; the lab's tests are the pattern, asserting invariants rather than timings [Lab: Q07OutputsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07OutputsTest.java).
- An alert on "seconds since the last successful poll", per partner and overall, rather than on errors: this failure produces no errors. Add a gauge of requests in flight per partner ([44](44-observability-logging-metrics-slos.md)).
- Make the health check cover the poller: a service whose only job has stopped should not report healthy.

**Follow-ups an interviewer will ask.**
- *Would virtual threads have prevented it?* No. A virtual thread blocked in `send` is still blocked; it is only cheaper. The fixed-rate task still never finishes, so it still never runs again ([14](14-concurrency-virtual-threads.md)).
- *Why didn't `connectTimeout(2s)` fire?* The partner accepted the connection, so there was nothing left for the connect timeout to bound; and for a reused pooled connection it does not apply at all [Doc: Java 25 API, HttpClient.Builder](https://docs.oracle.com/en/java/javase/25/docs/api/java.net.http/java/net/http/HttpClient.Builder.html).
- *Would `sendAsync` without a timeout have been safer?* The task would no longer block, so the schedule would keep running, but each poll of the silent partner would add a future that never completes and a connection that stays open, growing until something else breaks. A timeout is still required ([§8](#8-httpclient-and-the-library-changes-worth-knowing), Failure modes).
- *How is this different from the Java 8 version of the story?* There, `HttpURLConnection` defaults both timeouts to infinite and the thread pool fills one blocked thread at a time ([§8](#8-httpclient-and-the-library-changes-worth-knowing)). Here, the team did set a timeout, but on the wrong layer, and the fixed-rate scheduler turned one stuck call into a stopped service.

**Trap to avoid.** Searching the logs, or raising the log level, to find the error. There is no error: the absence of output is the symptom, and the first evidence to collect is a thread dump, not a log line.

</details>

<a id="q07-21"></a>
### Q07.21 · Concept · The library additions since Java 8 an interviewer expects you to know, and the exact `Math` methods
<!-- ledger: core-java-pdf-02-68 -->

An interviewer asks: "Which method gives you the absolute value of a number, and when can it lie? And beyond the language features, which library additions since Java 8 do you actually use, and which `Math` methods would you reach for when overflow must not go unnoticed?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** `Math.abs` gives the absolute value, and it lies once: `Math.abs(Integer.MIN_VALUE)` is still `Integer.MIN_VALUE`, because +2,147,483,648 does not fit in an `int`. `Math.absExact` (Java 15) throws `ArithmeticException` instead. It belongs to the `*Exact` family that started in Java 8 (`addExact`, `subtractExact`, `multiplyExact`, `incrementExact`, `decrementExact`, `negateExact`, `toIntExact`), grew `divideExact`, `floorDivExact` and `ceilDivExact` in 18, and `powExact` and `unsignedMultiplyExact` in 25. The library additions worth naming, by LTS step: `List.of` and `Optional` improvements and `HttpClient` by 11; `Stream.toList()`, `HexFormat` and `RandomGenerator` by 17; sequenced collections, `Math.clamp` and virtual threads by 21; stream gatherers by 25.

**Full explanation.**
- **Why `abs` wraps.** Integer arithmetic in Java is two's complement and silently wraps on overflow; the `int` range is asymmetric, so the negation of `MIN_VALUE` is itself. The mechanism is [Q01.04](01-java-oop-fundamentals.md#q01-04)'s; the same wrap makes `Integer.MIN_VALUE / -1` equal `Integer.MIN_VALUE` [Lab: Q07ScenariosTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07ScenariosTest.java).
- **The exact family.** Each method does the same arithmetic as the operator and throws `ArithmeticException` when the true result does not fit. The `@since` tags in the JDK 25 source give the timeline [Src: JDK 25, java.lang.Math](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Math.java):

| Since | Methods | What they catch |
|---|---|---|
| 8 | `addExact`, `subtractExact`, `multiplyExact`, `incrementExact`, `decrementExact`, `negateExact`, `toIntExact` | sums, products, `i++` and narrowing that wrap |
| 9 | `multiplyExact(long, int)` | the mixed-width product |
| 15 | `absExact` | `abs(MIN_VALUE)` |
| 18 | `divideExact`, `floorDivExact`, `ceilDivExact` (and the non-exact `ceilDiv`, `ceilMod`) | `MIN_VALUE / -1` |
| 21 | `clamp` | not exact: it saturates instead of throwing |
| 25 | `powExact`, `unsignedPowExact`, `unsignedMultiplyExact` | powers, and products of unsigned values |

In the lab, `absExact(Long.MIN_VALUE)` throws with "Overflow to represent absolute value of Long.MIN_VALUE", `floorDivExact(Integer.MIN_VALUE, -1)` with "integer overflow", `multiplyExact(Long.MAX_VALUE, 2)` with "long overflow"; `powExact(2, 30)` is 1,073,741,824 and `powExact(2, 31)` throws; `unsignedMultiplyExact(65_536, 65_535)` read with `Integer.toUnsignedString` is `4294901760`, and `unsignedMultiplyExact(65_536, 65_536)` throws "unsigned integer overflow" [Lab: Q07ScenariosTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07ScenariosTest.java). `clamp` and `absExact` against `int` are in [§8](#8-httpclient-and-the-library-changes-worth-knowing) [Lab: LibraryAdditionsTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s08/LibraryAdditionsTest.java).
- **The library additions, and who teaches them.** [§8](#8-httpclient-and-the-library-changes-worth-knowing) has the full map with the `@since` of every row. The ones an interviewer most often probes, each with its owner: unmodifiable `List.of`/`copyOf` and `Stream.toList()` ([04 §8](04-java-collections-internals.md#8-immutable-unmodifiable-and-fixed-size-lists)); `SequencedCollection`'s `getFirst`, `getLast` and `reversed` ([04 §1](04-java-collections-internals.md#1-the-collections-framework-interfaces-contracts-and-sequenced-collections)); `Optional.orElseThrow()`, `ifPresentOrElse` and `stream` ([05 §10](05-java-lambdas-streams-optional.md#10-optional-a-return-type-for-maybe-absent-results)); `takeWhile`, `mapMulti` and gatherers ([05](05-java-lambdas-streams-optional.md)); `String.isBlank`, `strip`, `lines`, `repeat` and `Files.readString` ([06 §6](06-java-exceptions-strings-io.md#6-strings-the-pool-compact-strings-concatenation-and-the-string-api)); `HttpClient` ([Q07.19](#q07-19)); virtual threads ([14](14-concurrency-virtual-threads.md)). The rest are small but real: `HexFormat` replaces the hex helpers people used to import from JAXB, `RandomGenerator` gives one interface over every generator, and `ProcessHandle` gives the JVM its own pid without native code.

**Follow-ups an interviewer will ask.**
- *Why not use `long` everywhere instead of the exact methods?* A wider type only moves the boundary: a `long` product of two large `long`s wraps the same way. The exact methods make the boundary an error you see, which matters for money, quantities and sizes that flow into allocation.
- *When is `clamp` right and `absExact` wrong?* When saturating is the business rule: a progress percentage, a retry delay capped at a maximum. When an out-of-range value means the input was wrong, throw instead.
- *Is there an `addExact` for `double`?* No: every exact method takes `int` or `long` [Src: JDK 25, java.lang.Math](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Math.java). Floating-point overflow does not wrap: "the operation overflows; the result is then an infinity of appropriate sign" [Doc: JLS 25 §15.18.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-15.html#jls-15.18.2), so the check there is `Double.isFinite` on the result.

**Trap to avoid.** Answering "`Math.abs`, it always returns a non-negative number". It returns a negative number for `MIN_VALUE`, and code such as `buckets[Math.abs(key.hashCode()) % n]` computes a negative index for a key whose hash code is `MIN_VALUE` (whenever `n` is not a power of two) and throws `ArrayIndexOutOfBoundsException`; `Math.floorMod(hash, n)` is the safe form ([Q01.04](01-java-oop-fundamentals.md#q01-04)).

</details>

<a id="q07-22"></a>
### Q07.22 · Difference · `Date`, `Calendar`, `GregorianCalendar` and `TimeZone` vs `java.time`: what went wrong with the old API and what replaces each type
<!-- ledger: core-java-pdf-02-10, core-java-pdf-02-47 -->

An interviewer asks: "You inherit a service full of `Date`, `Calendar`, `GregorianCalendar`, `TimeZone` and even a `SimpleTimeZone`. What is each of these, what goes wrong with them, and what would you replace each one with?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** They are the Java 1.0 and 1.1 date API, and all of them are mutable. `Date` is only an instant in milliseconds, despite its name and its `toString`; replace it with `Instant`. `Calendar` is an abstract, mutable instant plus a zone plus computed fields, with months from 0 and lenient field overflow; `GregorianCalendar` is its usual subclass. Replace them with `ZonedDateTime`, or with `LocalDate` and friends when the zone is not part of the value. `TimeZone` names a zone but silently turns an unknown ID into GMT; replace it with `ZoneId`, or `ZoneOffset` for a fixed offset. `SimpleTimeZone` holds one offset and one DST rule, so it cannot know a zone's history; replace it with a `ZoneId` backed by the tz database. `java.time` (Java 8) is immutable and thread-safe, and keeps "date", "date-time" and "instant" as separate types.

**Full explanation.** [§9](#9-date-and-time-from-date-and-calendar-to-javatime) has the mechanism and the table; here are the points an interviewer checks, each run in the lab.
- **`Date`.** "A specific instant in time, with millisecond precision" [Doc: Java 25 API, Date](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/Date.html). Its `toString` prints the JVM's default zone, which makes it look like it stores one: `new Date(0)` prints 1970 under UTC and 1969 under `America/Bogota` with the same `getTime()` [Lab: LegacyDateTimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s09/LegacyDateTimeTest.java). Mutable through `setTime`, so a `Date` used as a `HashMap` key and then changed cannot be found again (same test class).
- **`Calendar` and `GregorianCalendar`.** `Calendar.DECEMBER` is 11, `add` mutates the object, and a lenient calendar turns February 30 into March 2 [Lab: LegacyDateTimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s09/LegacyDateTimeTest.java). `GregorianCalendar` is the concrete Gregorian/Julian implementation that `Calendar.getInstance()` usually returns, but not always: the factory picks the calendar from the locale, so a Thai locale gets a Buddhist calendar and a `ja-JP-u-ca-japanese` locale a Japanese imperial one [Src: JDK 25, java.util.Calendar](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/Calendar.java). In the lab, the same instant in July 2026 reads `YEAR` 2026 from a `Locale.US` calendar and 2569 from a `th-TH` one [Lab: Q07ScenariosTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07ScenariosTest.java). Code that reads `Calendar.getInstance().get(YEAR)` therefore depends on the server's default locale.
- **`TimeZone`.** `getTimeZone` returns "the GMT zone if the given ID cannot be understood" [Doc: Java 25 API, TimeZone](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/TimeZone.html): `Europe/Berln` silently becomes GMT, where `ZoneId.of` throws [Lab: LegacyDateTimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s09/LegacyDateTimeTest.java).
- **`SimpleTimeZone`.** It "cannot handle historical changes in the offset from GMT and the daylight saving schedule" [Doc: Java 25 API, SimpleTimeZone](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/SimpleTimeZone.html). In the lab, a `SimpleTimeZone` with today's Central European rule (+01:00, summer time from the last Sunday of March to the last Sunday of October) says +02:00 for July 1979, while the tz database behind `ZoneId.of("Europe/Berlin")` says +01:00, because West Germany did not observe summer time that year [Lab: Q07ScenariosTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07ScenariosTest.java). One rule cannot describe a zone whose rules changed.
- **What replaces them.** `java.time` was designed from Joda-Time with immutable types as a goal [Doc: JEP 150](https://openjdk.org/jeps/150), and "all the classes are immutable and thread-safe" [Doc: Java 25 API, java.time](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/package-summary.html):

| Legacy | Replace with | Bridge (Java 8) |
|---|---|---|
| `Date` | `Instant` | `Date.from(instant)`, `date.toInstant()` |
| `Calendar`, `GregorianCalendar` | `ZonedDateTime`; `LocalDate`, `LocalDateTime` when no zone belongs to the value | `GregorianCalendar.from(zdt)`, `toZonedDateTime()` |
| `TimeZone` | `ZoneId` (`ZoneOffset` for a fixed offset) | `TimeZone.getTimeZone(zoneId)`, `toZoneId()` |
| `SimpleTimeZone` | `ZoneId` with the tz database's rules | none needed |
| `SimpleDateFormat` | `DateTimeFormatter` | none needed |

The bridges keep the instant; `Date` truncates to milliseconds [Lab: JavaTimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s09/JavaTimeTest.java), and `TimeZone.getTimeZone(Europe/Berlin).toZoneId()` comes back as `Europe/Berlin` [Lab: Q07ScenariosTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07ScenariosTest.java).

**Follow-ups an interviewer will ask.**
- *Are `Date` and `Calendar` deprecated?* The classes are not: in JDK 25 they carry no class-level `@Deprecated`; only `Date`'s field methods and constructors have been deprecated since 1.1 ([§9](#9-date-and-time-from-date-and-calendar-to-javatime), Version notes). They stay for compatibility, and new code should still not use them.
- *An old interface demands a `Date`. What do you do?* Keep `Instant` (or `ZonedDateTime`) everywhere inside, and convert at that one call with `Date.from(...)`; that is the shape [Ex07.1](#ex07-1) asks for.
- *Why is `SimpleDateFormat` the most dangerous of them?* It is mutable and not thread-safe, so a shared `static` instance can return wrong dates under load without any exception; `DateTimeFormatter` is immutable ([§9](#9-date-and-time-from-date-and-calendar-to-javatime), Failure modes).

**Trap to avoid.** Saying "`Date` stores a date in the server's time zone". It stores no zone and no date, only milliseconds since 1970-01-01T00:00Z; the zone appears only when the value is formatted, which is the source of most bugs with it.

</details>

<a id="q07-23"></a>
### Q07.23 · Concept · Choosing a `java.time` type: `Instant`, `LocalDateTime`, `ZonedDateTime`, `OffsetDateTime`, `Duration` vs `Period`, and `Clock`

An interviewer asks: "You are designing a booking service. For each of these, which `java.time` type do you use, and why: when a payment was captured, a customer's date of birth, a dentist appointment next spring in Madrid, a timestamp in a JSON API, a request timeout, a 30-day payment term? And how do you make code that asks for 'now' testable?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Pick the type by what you know and what the value means. Something that happened at one moment, such as a captured payment: `Instant`. A date with no time and no place, such as a birth date: `LocalDate`. A future appointment people will attend by the wall clock: a `LocalDateTime` plus the `ZoneId` (or a `ZonedDateTime`), so the zone's rules, not today's offset, decide the instant. A timestamp on the wire or in a database column: `OffsetDateTime` or `Instant`, which say exactly which moment they mean. Elapsed machine time, such as a timeout: `Duration`. A calendar amount, such as a 30-day term or a monthly subscription: `Period`. "Now" comes from an injected `Clock`, never from an argument-less `now()`.

**Full explanation.** The mental model and the DST rules are [§9](#9-date-and-time-from-date-and-calendar-to-javatime)'s; each choice below follows from what the type can and cannot express.
- **`Instant`** is a point on the UTC timeline and nothing else. It has no year or month: `Instant.EPOCH.get(ChronoField.YEAR)` throws `UnsupportedTemporalTypeException` ("Unsupported field: Year"), and so does `plus(1, ChronoUnit.MONTHS)` ("Unsupported unit: Months") [Lab: Q07ScenariosTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07ScenariosTest.java). That is the point: a month has no fixed length until you say where. Use it for event times, audit columns, token expiry and log timestamps.
- **`LocalDate`, `LocalTime`, `LocalDateTime`** are wall-clock readings without a place. `LocalDateTime` "cannot represent an instant on the time-line without additional information such as an offset or time-zone" [Doc: Java 25 API, LocalDateTime](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/LocalDateTime.html). Right for birth dates, opening hours and "what the user asked for"; wrong as "when it happened" ([§9](#9-date-and-time-from-date-and-calendar-to-javatime), Failure modes).
- **`ZonedDateTime`** is a local date-time plus a `ZoneId` and its rules. Arithmetic across a DST change follows the rules, and a gap or overlap resolves as documented [Lab: JavaTimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s09/JavaTimeTest.java). Right for a future appointment: if Spain changes its summer-time rules before next spring, the stored local time and zone still mean "10:00 in Madrid", while a stored offset would now point at the wrong hour.
- **`OffsetDateTime`** is a local date-time plus a fixed offset: one exact instant, written the way people read it. The class documentation recommends it "when communicating to a database or in a network protocol" [Doc: Java 25 API, OffsetDateTime](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/OffsetDateTime.html), and ISO-8601 strings such as `2026-07-01T14:00+02:00` map onto it. Watch its equality: two values for the same instant at different offsets are not `equals`, but they are `isEqual`, and `compareTo` is not 0 either, because "the comparison is based on the instant then on the local date-time" [Src: JDK 25, java.time.OffsetDateTime](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/time/OffsetDateTime.java) [Lab: Q07ScenariosTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07ScenariosTest.java). Compare instants, or normalize to UTC, before using them as keys.
- **`Duration` vs `Period`.** `Duration` counts seconds and nanoseconds, `Period` years, months and days; "a duration of one day is always exactly 24 hours", while a period "will add a conceptual day, trying to maintain the local time" [Doc: Java 25 API, Period](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/Period.html). Across Berlin's spring change, the two give 19:00 and 18:00 [Lab: JavaTimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s09/JavaTimeTest.java). They do not mix: `Duration.between` two `LocalDate`s throws ("Unsupported unit: Seconds"), while `Period.between(2026-01-31, 2026-03-01)` is one month and one day [Lab: Q07ScenariosTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07ScenariosTest.java).
- **`Clock`.** "Best practice for applications is to pass a `Clock` into any method that requires the current instant and time-zone" [Doc: Java 25 API, Clock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/Clock.html). Production wires `Clock.systemUTC()` (in Spring, a `Clock` bean); tests pass `Clock.fixed(...)` at the boundary they care about: midnight in the customer's zone, the night of a DST change. `InvoiceDates` in [§9](#9-date-and-time-from-date-and-calendar-to-javatime) is the pattern [Lab: InvoiceDatesTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s09/InvoiceDatesTest.java).

So, for the interviewer's list:

| Value | Type | Why |
|---|---|---|
| payment captured | `Instant` | one moment, no human interpretation |
| date of birth | `LocalDate` | a calendar date, the same everywhere |
| appointment next spring in Madrid | `LocalDateTime` + `ZoneId` (`ZonedDateTime`) | the zone's future rules decide the instant |
| timestamp in a JSON API | `OffsetDateTime` (or `Instant` as UTC) | unambiguous on the wire, ISO-8601 |
| request timeout | `Duration` | elapsed machine time |
| 30-day payment term | `Period` | calendar days; the cutoff keeps its wall-clock time |
| "now" | `Clock` | injectable and testable |

**Code.** The approach: show, in one test, why an `OffsetDateTime` key needs normalizing.
1. Build one instant at UTC and the same instant at +02:00.
2. Compare them three ways: `equals`, `isEqual` and their `toInstant()`.

```java
// Excerpt of labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07ScenariosTest.java
    @Test
    @DisplayName("Q07.23 · the same instant at two offsets: equals is false, isEqual is true")
    void q07_23_offsetEqualsVersusIsEqual() {
        OffsetDateTime utc = OffsetDateTime.of(2026, 7, 1, 12, 0, 0, 0, ZoneOffset.UTC);
        OffsetDateTime plusTwo = utc.withOffsetSameInstant(ZoneOffset.ofHours(2));

        assertThat(utc.equals(plusTwo)).isFalse();
        assertThat(utc.isEqual(plusTwo)).isTrue();
        assertThat(utc.toInstant()).isEqualTo(plusTwo.toInstant());
    }
```

**Follow-ups an interviewer will ask.**
- *How do you store the appointment in a relational database?* As the local date-time and the zone ID in two columns, because an instant or an offset computed today does not follow a rule change made before the appointment; how JDBC and JPA map each `java.time` type is [22](22-jdbc-and-connection-pooling.md)'s and [23](23-jpa-hibernate-fundamentals.md)'s, and what a PostgreSQL `timestamptz` column stores is [26](26-postgresql-internals.md)'s.
- *Is `ZonedDateTime` ever wrong for the wire?* Its `toString` appends the region in brackets (`2026-07-01T14:00+02:00[Europe/Madrid]`, observed on JDK 25 on 2026-12-01), a format the JDK itself calls "ISO-like" because it "extends the ISO-8601 extended offset date-time format" [Src: JDK 25, java.time.format.DateTimeFormatter](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/time/format/DateTimeFormatter.java), so a client that expects plain ISO-8601 may reject it. Send `OffsetDateTime` or an `Instant`, and the zone ID as its own field if the receiver needs the rules.
- *Why not `System.currentTimeMillis()` to measure a timeout?* It reads the wall clock, which can be adjusted while the program runs. `System.nanoTime()` "can only be used to measure elapsed time and is not related to any other notion of system or wall-clock time" [Src: JDK 25, java.lang.System](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/System.java); turn the difference into a `Duration` with `Duration.ofNanos`.

**Trap to avoid.** Choosing `LocalDateTime` "because the service runs in one zone". It works until the first DST change, the first server in another zone, or the first report read in another country; then values that look exact turn out to have no instant at all.

</details>

<a id="q07-24"></a>
### Q07.24 · Production scenario · Twice a year a nightly billing job runs twice, or not at all

*As the interviewer frames it:* "Our billing service runs a job every night at 02:30 Berlin time that charges every customer whose renewal falls on the previous day. Last Sunday in October, about 4,000 customers were charged twice. Last March, on a Sunday as well, nobody was charged that night, and support only noticed on Monday afternoon. The job is a Spring `@Scheduled(cron = \"0 30 2 * * *\", zone = \"Europe/Berlin\")` method, it has run for two years, and nothing else has ever gone wrong with it. What happened, how do you prove it, and how do you fix it for good?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Both dates are daylight-saving changes in Berlin, and 02:30 is exactly the hour that moves. On the last Sunday of March the clocks jump from 02:00 to 03:00, so 02:30 never happens that night and a trigger that waits for 02:30 skips the day. On the last Sunday of October the clocks go back from 03:00 to 02:00, so 02:30 happens twice, an hour apart, and the trigger fires twice. Spring's cron evaluation matches local wall-clock fields in the given zone, and it does exactly that. Prove it with the job-run records (none on the March date, two on the October date, 60 minutes apart in UTC) and the zone rules. Fix it by making the run idempotent per business date, so a second trigger does nothing, and by choosing a schedule that does not depend on a local hour that can vanish: run outside 02:00–03:00, or in UTC, or compute one run instant per business date. Prevent it with tests on the two change dates and an alert on "not exactly one run per business date".

**Full explanation.**

*What the symptoms tell you.* Two incidents, both on Sundays, both at night, both in a job that is otherwise flawless, and opposite effects (one run too many, one too few). A code bug would not pick two specific nights a year. A time-dependent input would, and the one input that changes twice a year on a Sunday night in Europe is the clock itself. The JDK's current rules for Berlin are a gap "SUNDAY on or after MARCH 25 at 01:00 UTC" and an overlap "SUNDAY on or after OCTOBER 25 at 01:00 UTC", that is, the last Sunday of each month (`getRules().getTransitionRules()`, observed on JDK 25 on 2026-12-01). In 2026, the JDK's rules put Berlin's changes at 02:00 on March 29 (a gap) and 03:00 on October 25 (an overlap) [Lab: JavaTimeTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s09/JavaTimeTest.java).

*Hypotheses, ranked.*
1. **The trigger matches a local time that does not exist, then exists twice.** Any trigger that fires "when the wall clock reads 02:30" behaves this way: a minute tick comparing `LocalTime.now(zone)` to 02:30, or a cron expression evaluated against local fields. In the lab, such a trigger run minute by minute from March 27 to March 31 fires on March 27, 28 and 30 only, and from October 23 to 27 fires on October 25 at 00:30Z and again at 01:30Z [Lab: Q07ScenariosTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07ScenariosTest.java). Spring's `CronExpression` in spring-context 7.0.10 shows the same pattern: from March 28 its next times for `0 30 2 * * *` in `Europe/Berlin` are March 30 and 31, and from October 24 they are 02:30+02:00 and 02:30+01:00 on October 25 (observed on 2026-12-01 by calling `CronExpression.next`). Its `next` searches forward for the next date-time whose fields match the expression, so a local time that does not exist is never matched and one that occurs twice is matched twice [Src: spring-context 7.0.10, CronExpression](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/support/CronExpression.java).
2. **Two instances ran the job.** In a cluster, every pod runs a `@Scheduled` method unless something coordinates them ([21](21-spring-boot-actuator-and-operations.md)). That gives double charges, but on every night, not only on one, and it does not explain the missing March run. A deployment that overlapped the old and new pods at 02:30 is a weaker version of the same: check the deployment history for that night.
3. **A retry after a timeout.** A job that failed half-way and was retried by an operator would charge part of the customers twice. The run records show a failure in between; here they do not.

*Evidence that separates them.*
- **The job-run table or log**, by business date, in UTC: on October 25, two starts at 00:30Z and 01:30Z from the same pod name confirm hypothesis 1, and rule out 2 (two pods would start at the same instant). On March 29, no start at all.
- **The payment ledger**: the duplicate charges carry two different creation instants one hour apart.
- **The zone rules**: `ZoneId.of("Europe/Berlin").getRules().nextTransition(instant)` gives each change with its instant and offsets (for 2026 it reports the gap at 2026-03-29T02:00+01:00 to +02:00, observed on JDK 25); the incidents line up with the changes exactly.
- **A replay**: the two lab tests above, or `CronExpression.next` called with the incident dates, reproduce both nights in milliseconds.

*Fix.*
- **Make the job idempotent per business date first.** This is the fix that matters, because it also covers hypotheses 2 and 3. The run is keyed by the date it bills for: a second trigger for the same date finds the key taken and does nothing; a failed run releases it so it can be retried. In production the key is a row with a unique constraint (or the charge itself carries an idempotency key per customer and billing period) ([43](43-distributed-transactions-and-data-patterns.md)).
- **Then make the schedule unambiguous.** Options, from simplest: move the job out of the 02:00–03:00 window (for example 04:30 local), because Berlin's changes happen at 01:00 UTC, which is 02:00 or 03:00 local; or schedule in UTC (`zone = "UTC"`) and accept that the local run time shifts by an hour in summer; or compute one run instant per business date with `java.time`'s documented resolution, so the March run moves to 03:30 and the October run takes the earlier 02:30.
- **Repair the damage**: refund the duplicate charges found by the ledger query above, and run March 29's billing for that business date, which the idempotency key makes safe to run now.

*Prevention and what to monitor.*
- Tests for any scheduled job at the two change dates of the current year, in the zone it runs in, with a fixed `Clock` ([§9](#9-date-and-time-from-date-and-calendar-to-javatime)); a test in UTC never sees the problem, because UTC has no DST: in the lab the same trigger fires exactly once a day in UTC across both weeks [Lab: Q07ScenariosTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07ScenariosTest.java).
- An alert on "runs per business date ≠ 1" for every daily job, checked the morning after; it fires on a skipped run as well as a doubled one, which an error-rate alert never does.
- A review rule: no local cron time between 01:00 and 03:00 in a zone with DST, unless the job is idempotent and the team has decided what happens on the change nights.

**Code.** The approach: key every run by its business date, and resolve one instant per date.
1. `runInstant` attaches the zone to the business date and run time; `atZone` moves a time in a gap forward and keeps the earlier offset in an overlap.
2. `runOnce` claims the date before running; a second claim returns `false`, and a failure releases the claim.

```java
// Excerpt of labs/java-language/src/main/java/dev/interview/javalanguage/m07/outputs/Q07_24.java
    // The fix, part 1: one instant per business date. A gap moves the run forward, an overlap takes the
    // earlier offset (ZonedDateTime's documented rules).
    public static Instant runInstant(LocalDate businessDate, LocalTime runAt, ZoneId zone) {
        return businessDate.atTime(runAt).atZone(zone).toInstant();
    }

    // The fix, part 2: the run is keyed by its business date, so a second trigger for the same date does
    // nothing. A failed run releases its key so it can be retried. In production the key is a unique row.
    public static final class BillingRunLedger {

        private final Set<LocalDate> completed = ConcurrentHashMap.newKeySet();

        public boolean runOnce(LocalDate businessDate, Runnable billing) {
            if (!completed.add(businessDate)) {
                return false;
            }
            try {
                billing.run();
                return true;
            } catch (RuntimeException e) {
                completed.remove(businessDate);
                throw e;
            }
        }
    }
```

In the lab, `runInstant` gives 01:30Z (03:30 local) for March 29, 2026, 00:30Z (02:30+02:00) for October 25 and 01:30Z for October 26; the ledger runs October 24 once, refuses the second trigger, and lets a failed October 25 run be retried [Lab: Q07ScenariosTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07ScenariosTest.java).

**Follow-ups an interviewer will ask.**
- *Would `fixedRate = 24h` instead of cron have avoided it?* It would never skip or double, because it counts elapsed time; but the run then drifts by an hour of local time at each change, and after a restart it starts counting from the restart. Acceptable for housekeeping, wrong for "bill at night".
- *Why not just set the servers to UTC?* The `zone` attribute already overrides the server zone for this job: it is "a time zone for which the cron expression will be resolved" [Src: spring-context 7.0.10, Scheduled](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/annotation/Scheduled.java), so the server's zone is not the cause. Running the schedule in UTC does avoid the gap and the overlap, at the cost of a local run time that moves twice a year; the idempotency key is still needed for retries and multiple pods.
- *How do you run it on only one of five pods?* With a lock shared by the pods (a database row lock or a lease) or an external scheduler that starts one job instance; that is [21](21-spring-boot-actuator-and-operations.md)'s topic, and it does not replace the idempotency key, because a lock that expires during a long run lets a second pod in.

**Trap to avoid.** Fixing it with "skip if a run started in the last 60 minutes". That hides October's double run and does nothing for March's missing run, and the next job scheduled at 02:59 or one with a longer run breaks it again. Key the run by its business date.

</details>

<a id="q07-25"></a>
### Q07.25 · Production scenario · After the move from Java 11 to 17, the service fails at start-up with `InaccessibleObjectException`

*As the interviewer frames it:* "We moved a Spring Boot 2.7 order service from a Java 11 base image to Java 17. The pods now crash at start-up: bean creation fails with `java.lang.reflect.InaccessibleObjectException: Unable to make field transient java.lang.Object[] java.util.ArrayList.elementData accessible: module java.base does not \"opens java.util\" to unnamed module @2b2fa4f7`, thrown from a serialization library we use for the order cache. Our CI is green, because it still runs the tests on JDK 11. On Java 11 the service had been running for two years. We rolled back. What happened, and what is the right fix?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** The serialization library reaches into the private fields of JDK classes with `setAccessible(true)`. Since Java 9 the JDK's packages belong to modules that do not open them to class-path code; Java 9 to 15 still allowed it by default with a single warning at start-up, Java 16 denied it by default, and Java 17 removed the switch to allow it (JEP 403). So the library's first deep reflection into `java.util` now throws `InaccessibleObjectException`, at start-up because the cache is built during bean creation. The message names everything you need: the member, the module (`java.base`) and the package to open (`java.util`). The right fix is a library version that no longer needs the access. If none exists yet, open exactly that package with `--add-opens java.base/java.util=ALL-UNNAMED` (or `Add-Opens` in the executable JAR's manifest), as a tracked, temporary exception. `--illegal-access=permit` no longer does anything. Prevent it by running the tests on the target JDK, and by listing every illegal access on the old JDK before the move.

**Full explanation.**

*What the symptoms tell you.* A failure at start-up, on every pod, right after a JDK change and nothing else, with an exception from `java.lang.reflect` that names a JDK class: this is the JDK's strong encapsulation, not a bug in the order service. The message has a fixed shape: "Unable to make *member* accessible: module *M* does not \"opens *package*\" to unnamed module @…". "Unnamed module" means the caller is on the class path, which is where a Spring Boot application's code and libraries run ([§7](#7-the-module-system-jpms), [Q07.18](#q07-18)).

*Hypotheses, ranked.*
1. **Deep reflection into a JDK package by a library.** The exception and the stack trace say so: `InaccessibleObjectException` comes from `setAccessible`, and the frames under it belong to the library. JEP 403 lists the kinds of code it breaks, among them frameworks that call `ClassLoader.defineClass` reflectively and code that manipulates `sun.util.calendar.ZoneInfo` [Doc: JEP 403](https://openjdk.org/jeps/403).
2. **A static reference to a JDK-internal class**, compiled against an internal API that is no longer exported. That fails with `IllegalAccessError` ("module java.base does not export sun.security.x509 to unnamed module", observed on JDK 25 on 2026-12-01 for a class compiled with `--add-exports` and run without it), not with `InaccessibleObjectException`, and `jdeps --jdk-internals` finds it in the JAR ([§10](#10-migration-paths-from-java-8-to-25)). The exception type rules it out here.
3. **A launcher option that changed meaning.** A start script that relies on `--illegal-access=permit` runs on 17, but the option only prints a warning and has no effect. That is why "we already had the flag" does not help.

*Evidence that confirms it.*
- **The message**, which names member, module and package. In the lab, a probe that calls `setAccessible(true)` on `ArrayList.elementData` from the class path prints exactly this message on JDK 25, with exit code 0 because the probe catches it [Lab: Q07ScenariosTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07ScenariosTest.java).
- **The Java 11 logs.** Under the default `--illegal-access=permit` (the default from JDK 9 through 15), "the first reflective-access operation to any such element causes a warning to be issued, but no warnings are issued after that point" [Doc: JEP 403](https://openjdk.org/jeps/403). The warning has the form "WARNING: Illegal reflective access by $PERPETRATOR to $VICTIM", where the perpetrator is the calling class with its JAR [Doc: JEP 261](https://openjdk.org/jeps/261). Search two years of start-up logs for "An illegal reflective access operation has occurred": it names the library, and it has been predicting this failure since the service moved to 11. Because the default mode shows only the first access, there may be more.
- **A run of the same build on JDK 16** (where `deny` was the default but the option still worked), or on 11 with `--illegal-access=deny`, reproduces the failure while the old JDK can still list the rest with `--illegal-access=warn` and `debug`, which is the procedure JEP 403 recommends for finding every access [Doc: JEP 403](https://openjdk.org/jeps/403).

*Fix.*
- **Upgrade the library.** JEP 403's own advice: "update to the latest versions of the components upon which your application depends" [Doc: JEP 403](https://openjdk.org/jeps/403). Most maintainers replaced internal access with standard APIs years ago; check the library's release notes for the first version that supports 17, and run your tests with it on 17.
- **If no fixed version exists, open exactly one package.** `--add-opens java.base/java.util=ALL-UNNAMED` opens `java.util` to class-path code and nothing else; the lab's probe then reads the field [Lab: Q07ScenariosTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07ScenariosTest.java). For an application started with `java -jar`, the main manifest attribute `Add-Opens: java.base/java.util` has "the same meaning", but these attributes "are interpreted only in the main executable JAR file of an application ... they are ignored in all other JAR files" [Doc: JEP 261](https://openjdk.org/jeps/261): in the lab, the same JAR opens `java.util` when started with `-jar` and does not when put on `-cp` [Lab: Q07ScenariosTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07ScenariosTest.java). Put the option where the start command lives (the Dockerfile `ENTRYPOINT` or `JDK_JAVA_OPTIONS`), with a comment naming the library and a ticket to remove it.
- **What does not work.** `--illegal-access=permit` on 17 or later: "any use of this option ... will have no effect other than to issue a warning message" [Doc: JEP 403](https://openjdk.org/jeps/403); in the lab on JDK 25 the JVM prints "Ignoring option --illegal-access=permit; support was removed in 17.0" and the probe still fails [Lab: Q07ScenariosTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07ScenariosTest.java). Opening every package "to be safe" switches off the protection for the whole JVM ([§10](#10-migration-paths-from-java-8-to-25), Best practices).

*Prevention and what to monitor.*
- Run CI on the JDK the image runs: the build that tested on 11 and shipped on 17 is the root cause of the outage, not the library ([§10](#10-migration-paths-from-java-8-to-25)).
- Before the next upgrade, start the service on the old JDK with every code path exercised and collect the reflective-access warnings; run `jdeps --jdk-internals` on every JAR for the static uses, which reflection warnings do not show [Lab: UpgradeCheckTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s10/UpgradeCheckTest.java).
- Alert on JVM warning lines at start-up (`WARNING:`, `Ignoring option`) after a deployment; each one is a future failure announced in advance.
- Keep a register of every `--add-opens` with its owner library and the version that will remove it.

**Code.** The approach: reduce the library's start-up call to one probe, then run it with the different launcher options.
1. Look the class up by name and call `setAccessible(true)` on a private field, as a reflection-based serializer does.
2. Report the outcome instead of throwing, so one run shows a closed package (`java.util`) and an open one (`sun.misc`).

```java
package dev.interview.javalanguage.m07.outputs;

import java.lang.reflect.Field;

// Q07.25: what an old serialization library does at start-up, reduced to one call: deep reflection into a
// JDK class. Run in a child JVM with and without --add-opens, and as an executable JAR with Add-Opens.
public final class Q07_25 {

    private Q07_25() {}

    public static void main(String[] args) {
        System.out.println("elementData: " + probe("java.util.ArrayList", "elementData"));
        System.out.println("theUnsafe: " + probe("sun.misc.Unsafe", "theUnsafe"));
    }

    // Looks the class up by name, as libraries do, and reports the outcome instead of throwing.
    static String probe(String className, String fieldName) {
        try {
            Field field = Class.forName(className).getDeclaredField(fieldName);
            field.setAccessible(true);
            return "accessible";
        } catch (RuntimeException | ReflectiveOperationException e) {
            return e.getClass().getSimpleName() + ": " + e.getMessage();
        }
    }
}
```
<sub>Source: [labs/java-language/src/main/java/dev/interview/javalanguage/m07/outputs/Q07_25.java](../labs/java-language/src/main/java/dev/interview/javalanguage/m07/outputs/Q07_25.java)</sub>

On JDK 25, from the class path the first line is the `InaccessibleObjectException` message quoted in the question and the second is `theUnsafe: accessible`; with `--add-opens java.base/java.util=ALL-UNNAMED`, or from an executable JAR whose manifest has `Add-Opens: java.base/java.util`, both lines say `accessible` [Lab: Q07ScenariosTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/outputs/Q07ScenariosTest.java).

**Follow-ups an interviewer will ask.**
- *Why does `sun.misc.Unsafe` still work?* JEP 403 deliberately left the critical internal APIs alone: "the `sun.misc` and `sun.reflect` packages will still be exported by the `jdk.unsupported` module, and will still be open" [Doc: JEP 403](https://openjdk.org/jeps/403). In the lab, `theUnsafe` is accessible without any option. Its memory-access methods are a separate story: `[Deprecated for removal since Java 23 — use VarHandle or the FFM API]` [Doc: JEP 471](https://openjdk.org/jeps/471), with a warning on first use since JDK 24 [Doc: JEP 498](https://openjdk.org/jeps/498) ([§10](#10-migration-paths-from-java-8-to-25)).
- *Why did it work on Java 16 with a flag, and not on 17?* On 16, `deny` was the default but `--illegal-access=permit` could still restore the old behavior; 17 made the option obsolete [Doc: JEP 403](https://openjdk.org/jeps/403). Teams that set the flag on 16 met the failure again on 17.
- *Is `--add-opens` a security problem?* It widens access only for the package named, and only for class-path code, so it is far narrower than the old `permit` mode; but every opened package is one where any library on the class path can read and change JDK internals, so it is a debt to pay off, not a configuration ([§7](#7-the-module-system-jpms)).

**Trap to avoid.** Answering "add `--illegal-access=permit`" or "add `--add-opens` for every package in the stack trace and move on". The first does nothing since 17; the second silences the symptom, leaves a library that depends on JDK internals in place, and breaks again when that internal field changes.

</details>

<a id="q07-26"></a>
### Q07.26 · Design · Plan the upgrade of a Java 8 Spring Boot 2 service to Java 25: order, tools, removed APIs, and what is not a Java change

An interviewer asks: "You own a payments service on Java 8 and Spring Boot 2.5, with Hibernate, a SOAP client and a few internal libraries. The company wants it on Java 25 and a supported Spring Boot within two quarters, without a freeze on feature work. Walk me through the plan: the order of the steps, the tools you would use, what will break, and which of those changes are not Java changes at all."

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Change one thing at a time, and keep each step deployable and reversible. First, still on Java 8, move to the last Boot 2.7 release, which runs on Java 8 through 21, and upgrade the libraries. Then run `jdeps` and `jdeprscan` on the application and every JAR, and fix what they find, notably the Java EE APIs removed in Java 11 and the JDK internals closed in 17. Move the runtime to Java 17 with the bytecode still at `--release 8`, run a canary, then raise `--release`. Then move to Spring Boot 3, which needs Java 17 and brings the `javax` → `jakarta` rename. Then Java 21 and 25 the same way, and finally Spring Boot 4. The tools are the JDK's (`javac --release`, `jdeps`, `jdeprscan`), Spring Boot's properties migrator, the test suite run on the target JDK, and a canary. What is not a Java change: `javax` → `jakarta`, renamed configuration properties, and the new Spring, Hibernate and servlet-container versions. They come with Spring Boot 3, whatever the JDK.

**Full explanation.** The JDK side of each step, and why the order works, is [§10](#10-migration-paths-from-java-8-to-25); here is the plan, with the constraint that decides each step.

*The constraints that fix the order.* The Spring Boot generations overlap with the JDKs like this (each line from that release's "System Requirements" page):

| Spring Boot | Requires | Compatible up to | Basis |
|---|---|---|---|
| 2.7.18 (last 2.7) | Java 8 | Java 21 | [Doc: Spring Boot 2.7.18, System Requirements](https://github.com/spring-projects/spring-boot/blob/v2.7.18/spring-boot-project/spring-boot-docs/src/docs/asciidoc/getting-started/system-requirements.adoc) |
| 3.0.0 | Java 17 | Java 19 | [Doc: Spring Boot 3.0.0, System Requirements](https://github.com/spring-projects/spring-boot/blob/v3.0.0/spring-boot-project/spring-boot-docs/src/docs/asciidoc/getting-started/system-requirements.adoc) |
| 3.5.16 | Java 17 | Java 25 | [Doc: Spring Boot 3.5.16, System Requirements](https://github.com/spring-projects/spring-boot/blob/v3.5.16/spring-boot-project/spring-boot-docs/src/docs/antora/modules/ROOT/pages/system-requirements.adoc) |
| 4.1.2 | Java 17 | Java 27 | [Doc: Spring Boot 4.1.2, System Requirements](https://github.com/spring-projects/spring-boot/blob/v4.1.2/documentation/spring-boot-docs/src/docs/antora/modules/ROOT/pages/system-requirements.adoc) |

So Java 17 is the meeting point: the last Boot 2.7 runs on it, and Boot 3 requires it. The JDK can move from 8 to 17 under Boot 2.7, and Boot can move from 2 to 3 on 17, but neither move needs the other to happen in the same release. Spring Boot 3.5's open-source support ended on 2026-06-30 ([VERSIONS](../VERSIONS.md)), so the plan ends on Boot 4.1.

*The plan.*
1. **On Java 8: dependencies first.** Upgrade to Boot 2.7.18 and to each library's newest version that still supports Java 8, starting with those that touch JDK internals or bytecode (serialization, mocking, agents, ORM), because they break first on a new JDK ([§10](#10-migration-paths-from-java-8-to-25), Best practices). Add `spring-boot-properties-migrator` with `runtime` scope for the Boot upgrades: it can "analyze your application's environment and print diagnostics at startup, but also temporarily migrate properties at runtime", and must be removed afterwards [Doc: Spring Boot 4.1.2, Upgrading](https://github.com/spring-projects/spring-boot/blob/v4.1.2/documentation/spring-boot-docs/src/docs/antora/modules/ROOT/pages/upgrading.adoc). Fix deprecation warnings.
2. **Inventory with the JDK's tools, run on the target JDK.** `jdeps --missing-deps` names classes the new JDK no longer has, such as `javax.xml.bind.DatatypeConverter`; `jdeps --jdk-internals` names uses of internal APIs; `jdeprscan --for-removal` names calls to APIs on their way out, such as `Thread.stop` [Lab: UpgradeCheckTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/s10/UpgradeCheckTest.java). Run them on the application and on every JAR it ships. Neither sees reflection, so also run the service on Java 8 or 11 with every path exercised and collect the "illegal reflective access" warnings ([Q07.25](#q07-25)).
3. **Fix what the inventory found, still on Java 8.** The SOAP client needs JAXB and JAX-WS as libraries, because JEP 320 removed those modules in 11 ([§10](#10-migration-paths-from-java-8-to-25), Production scenario). Libraries that reflect into JDK internals need versions that do not ([Q07.25](#q07-25)). Remove launcher options that no longer exist: CMS flags, `--illegal-access`, any Security Manager settings ([§10](#10-migration-paths-from-java-8-to-25)), and search `JAVA_TOOL_OPTIONS`, Dockerfiles and Helm values for them too.
4. **Java 17 runtime, old bytecode.** Change the base image to 17 and build with JDK 17 but `--release 8`; deploy as a canary next to the Java 8 pods and compare errors, latency and memory on the same traffic. Then raise `--release` to 17 in a separate change, which turns any remaining removed API into a compile error ([§10](#10-migration-paths-from-java-8-to-25)). Each step rolls back on its own.
5. **Spring Boot 3 on Java 17.** This is the step with the largest diff and it is not a Java change: Jakarta EE 9 moved the APIs to `jakarta.*`, so every `javax.servlet`, `javax.persistence` and `javax.validation` import changes, and generated code (the SOAP client) is regenerated for the new namespace ([§10](#10-migration-paths-from-java-8-to-25), Framework vs language). Go straight to the latest 3.5.x, which runs on 17 through 25; the configuration and behavior changes are [20](20-spring-boot-autoconfiguration-and-config.md)'s, and the Hibernate changes [23](23-jpa-hibernate-fundamentals.md)'s.
6. **Java 21, then 25, the same way as step 4.** Runtime first, then `--release`. What changes here is behavior more than API: UTF-8 is the default charset from 18 ([Q06.22](06-java-exceptions-strings-io.md#q06-22)), `Thread.stop` throws from 20 and `Thread.suspend` is gone from 23 ([§10](#10-migration-paths-from-java-8-to-25)), the Security Manager cannot be enabled from 24, and garbage-collector defaults and tuning flags move ([09 § 4](09-jvm-garbage-collection.md#4-hotspot-collectors-and-how-the-jvm-picks-one)). Bytecode tools (agents, coverage, mocking) must support class-file version 69 before `--release 25`.
7. **Spring Boot 4.1** on Java 25, with the properties migrator again, then remove it.

*Making it safe without a freeze.* Every step lands on the main branch behind the normal release process, so feature work continues on top of it; the build fails on removal warnings in your own code; CI runs the tests on the JDK the image runs, never an older one; each runtime step goes out as a canary with production launch options; and a log line at start-up records `Runtime.version()` and the JVM's input arguments, so every incident can be tied to the JDK and options that ran it ([§10](#10-migration-paths-from-java-8-to-25), Failure modes).

*The trade-off: steps or a jump.* Going from 8 to 25 in one change is possible, because the target JDK's compiler and `jdeps` report all the removals at once ([§10](#10-migration-paths-from-java-8-to-25), Misconceptions). The cost is diagnosis: when the canary fails, you do not know whether the JDK, Boot, Hibernate or a library caused it. Steps cost more deployments and less risk; for a payments service, the steps win.

**Follow-ups an interviewer will ask.**
- *Why not move to Boot 3 first?* It needs Java 17 [Doc: Spring Boot 3.0.0, System Requirements](https://github.com/spring-projects/spring-boot/blob/v3.0.0/spring-boot-project/spring-boot-docs/src/docs/asciidoc/getting-started/system-requirements.adoc), so the JDK has to move first, and Boot 2.7.18 makes that possible because it already runs on 17 (and up to 21).
- *Which of these failures would you find only in production without the canary?* The ones that need a code path to run: a removed class in a library called only by one integration (the SOAP client), deep reflection that happens lazily, and changed defaults that throw nothing, such as the charset and locale data ([§10](#10-migration-paths-from-java-8-to-25), Failure modes).
- *Should the service use the module system after the move?* No: a Spring Boot application stays on the class path, and the upgrade does not need `module-info.java` ([Q07.18](#q07-18)).
- *What about the new language features?* They are not part of the upgrade. Adopt records, sealed types and pattern matching in new code once the build is on `--release 17` or later ([Q07.14](#q07-14)), and never with preview features ([Q07.03](#q07-03)).

**Trap to avoid.** Treating "Java 17 + `jakarta`" as one change. The JDK never renamed a package; Spring Boot 3 and Jakarta EE 9 did. Doing both in one step doubles the diff and hides which side broke, and a team that believes the rename is a Java change will search-and-replace `javax.sql` and `javax.crypto`, which never moved ([§10](#10-migration-paths-from-java-8-to-25), Misconceptions).

</details>

## Hands-on exercises

<a id="ex07-1"></a>
### Exercise 07.1 · Replace a legacy billing calendar with `java.time`

**Problem.** A subscription service bills each customer once a month and runs its charging job every night at 02:30 in the company's zone, `Europe/Berlin`. Its date logic still lives in a Java 7 class, `LegacyBillingDates`, and it fails in four ways [§9](#9-date-and-time-from-date-and-calendar-to-javatime) describes: its `Calendar`s and its formatter take the JVM's default zone, so the same code computes other dates on a host with another default; "now" is `new Date()`, so no test can choose the moment; one lenient `SimpleDateFormat` is shared by every thread, against its documented contract; and each period end is computed by adding a month to the previous one. Replace it with `BillingCalendar`, constructed with a `Clock` and a `ZoneId`, and keep `java.util.Date` only where old interfaces still demand it.

```java
package dev.interview.javalanguage.m07.ex1.legacy;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;

// The starting code of Ex07.1, kept for comparison: Java 7 style, before the migration.
// Every Calendar here takes the JVM's default zone, "now" is read from the system clock, and the
// formatter is one lenient, mutable instance shared by every thread that calls parse or format.
public final class LegacyBillingDates {

    private static final SimpleDateFormat FORMAT = new SimpleDateFormat("yyyy-MM-dd");

    // Adds one month to whatever the previous period end was, so a clamped day sticks.
    public Date nextPeriodEnd(Date start) {
        Calendar calendar = Calendar.getInstance();
        calendar.setTime(start);
        calendar.add(Calendar.MONTH, 1);
        return calendar.getTime();
    }

    // Today's run at hour:minute in the default zone, or tomorrow's if it has passed.
    public Date nextRun(int hour, int minute) {
        Calendar calendar = Calendar.getInstance();
        calendar.set(Calendar.HOUR_OF_DAY, hour);
        calendar.set(Calendar.MINUTE, minute);
        calendar.set(Calendar.SECOND, 0);
        calendar.set(Calendar.MILLISECOND, 0);
        if (!calendar.getTime().after(new Date())) {
            calendar.add(Calendar.DAY_OF_MONTH, 1);
        }
        return calendar.getTime();
    }

    public static String format(Date date) {
        return FORMAT.format(date);
    }

    public static Date parse(String text) throws ParseException {
        return FORMAT.parse(text);
    }
}
```
<sub>Source: [labs/java-language/src/main/java/dev/interview/javalanguage/m07/ex1/legacy/LegacyBillingDates.java](../labs/java-language/src/main/java/dev/interview/javalanguage/m07/ex1/legacy/LegacyBillingDates.java)</sub>

**Constraints.** JDK only. `BillingCalendar` takes exactly two constructor arguments, the `Clock` and the `ZoneId`, and reads nothing else from its environment: no argument-less `now()`, no `ZoneId.systemDefault()`, no `TimeZone`. The class is immutable, so one instance can serve every thread. `Date` ↔ `Instant` conversion lives in one adapter class at the boundary. The legacy class stays in its own `legacy` package as the reference for this exercise; in a real migration it is deleted once its callers have moved.

**Acceptance criteria.**
- [ ] (1) `nextPeriodEnd(LocalDate start)` adds one month with month-end clamping: January 31 → February 28 (or 29 in a leap year), February 29 → March 29; and `periodEnd(LocalDate anchor, int n)` counts the n-th period from the anchor, so a schedule anchored on January 31 returns to March 31 instead of sticking at the 28th.
- [ ] (2) `nextRun(LocalTime at)` returns the next `Instant`, strictly after the clock's instant, at which the job must run in the configured zone: in a DST gap the run moves to the first valid instant after the gap; in an overlap it runs once, at the earlier offset.
- [ ] (3) `parse` and `format` use one `DateTimeFormatter` constant with `uuuu` and `ResolverStyle.STRICT`, reject `2026-02-30`, and give the same results from 8 parallel threads (an invariant over all results, no timing).
- [ ] (4) A boundary adapter converts `Date` ↔ `Instant` without changing the instant.
- [ ] (5) No `java.util.Date`, `Calendar` or `SimpleDateFormat` outside the adapter class, asserted by a test that reads the source files.
- [ ] (6) Every test uses a fixed `Clock` and never the system zone.

<details><summary>Hint 1</summary>

For (2), ask the zone's rules about the local date-time before converting it. `ZoneRules.getTransition(LocalDateTime)` returns `null` in the normal case and a `ZoneOffsetTransition` when the local time is in a gap or an overlap; the transition knows which one it is and the instant it happens. What does `ZonedDateTime.of` do with 02:30 on the gap day, and is that the policy the criterion asks for?

</details>

<details><summary>Hint 2</summary>

"Runs once" in an overlap is a property of the sequence of runs, not of one call. Write `nextRun` as "today's run if it is still ahead, else tomorrow's", then simulate a scheduler: start from a fixed instant, call `nextRun`, move the clock to the result, repeat for a year, and count the runs per local date.

</details>

<details><summary>Worked solution</summary>

**Approach.** Move every implicit input into the constructor and every date rule into a `java.time` call whose behavior is documented, then keep the one remaining decision, what to do in a gap, as explicit code.
1. **Inputs.** The constructor takes the `Clock` and the `ZoneId`. "Now" is `clock.instant()` and "today" is `LocalDate.ofInstant(now, zone)`, so neither the JVM's default zone nor the system clock is read, which is the class documentation's advice for testable code [Doc: Java 25 API, Clock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/Clock.html).
2. **Period ends.** `periodEnd(anchor, n)` is `anchor.plusMonths(n)`, which keeps the day of month when it can and otherwise uses the last valid day [Doc: Java 25 API, LocalDate](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/LocalDate.html); `nextPeriodEnd(start)` is `periodEnd(start, 1)`. Counting from the anchor is what keeps the 31st: the clamp happens once per call and is never fed back in ([§9](#9-date-and-time-from-date-and-calendar-to-javatime)).
3. **Runs.** Compute the run for today's local date; if it is not after now, compute tomorrow's. For one date: `zone.getRules().getTransition(local)` is `null` in the normal case and a transition for a gap or an overlap [Src: JDK 25, java.time.zone.ZoneRules](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/time/zone/ZoneRules.java). For a gap, return `transition.getInstant()`, "the first instant that the 'after' offset applies" [Src: JDK 25, java.time.zone.ZoneOffsetTransition](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/time/zone/ZoneOffsetTransition.java): 03:00 local, the first valid instant after the gap. Otherwise convert with `atZone(zone).withEarlierOffsetAtOverlap()`, which picks the earlier of two offsets and changes nothing outside an overlap [Doc: Java 25 API, ZonedDateTime](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/ZonedDateTime.html).
4. **Text.** One `static final` formatter, `ofPattern("uuuu-MM-dd").withResolverStyle(ResolverStyle.STRICT)`: immutable and thread-safe, and strict only because it is asked to be ([§9](#9-date-and-time-from-date-and-calendar-to-javatime)) [Doc: Java 25 API, DateTimeFormatter](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/format/DateTimeFormatter.html).
5. **The boundary.** `LegacyDateAdapter` is two static methods over the Java 8 bridges, `Date.from(Instant)` and `Date.toInstant()`.

```java
package dev.interview.javalanguage.m07.ex1;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.time.zone.ZoneOffsetTransition;
import java.util.Objects;

// Billing dates in one configured zone. "Now" comes from the injected Clock and the zone from the
// constructor, never from the JVM defaults; every value is immutable, so one instance serves every thread.
public final class BillingCalendar {

    // uuuu is the proleptic year; STRICT rejects 2026-02-30 instead of turning it into 2026-02-28.
    private static final DateTimeFormatter BILLING_DATE =
            DateTimeFormatter.ofPattern("uuuu-MM-dd").withResolverStyle(ResolverStyle.STRICT);

    private final Clock clock;
    private final ZoneId zone;

    public BillingCalendar(Clock clock, ZoneId zone) {
        this.clock = Objects.requireNonNull(clock);
        this.zone = Objects.requireNonNull(zone);
    }

    public LocalDate nextPeriodEnd(LocalDate start) {
        return periodEnd(start, 1);
    }

    // The n-th period end, always counted from the anchor: plusMonths clamps (Jan 31 -> Feb 28),
    // and counting from the anchor lets March 31 come back instead of sticking at the 28th.
    public LocalDate periodEnd(LocalDate anchor, int period) {
        return anchor.plusMonths(period);
    }

    // The first run strictly after the clock's instant, at the local time `at` in the configured zone.
    public Instant nextRun(LocalTime at) {
        Instant now = clock.instant();
        LocalDate today = LocalDate.ofInstant(now, zone);
        Instant run = runOn(today, at);
        return run.isAfter(now) ? run : runOn(today.plusDays(1), at);
    }

    // A local time in a gap does not exist: run at the first valid instant after it (the transition).
    // A local time in an overlap exists twice: run once, at the earlier offset.
    private Instant runOn(LocalDate date, LocalTime at) {
        LocalDateTime local = date.atTime(at);
        ZoneOffsetTransition transition = zone.getRules().getTransition(local);
        if (transition != null && transition.isGap()) {
            return transition.getInstant();
        }
        return local.atZone(zone).withEarlierOffsetAtOverlap().toInstant();
    }

    public static String format(LocalDate date) {
        return BILLING_DATE.format(date);
    }

    public static LocalDate parse(String text) {
        return LocalDate.parse(text, BILLING_DATE);
    }
}
```
<sub>Source: [labs/java-language/src/main/java/dev/interview/javalanguage/m07/ex1/BillingCalendar.java](../labs/java-language/src/main/java/dev/interview/javalanguage/m07/ex1/BillingCalendar.java)</sub>

```java
package dev.interview.javalanguage.m07.ex1;

import java.time.Instant;
import java.util.Date;

// The only place in the solution that knows java.util.Date: old interfaces that still take or return
// a Date are adapted here, at the boundary, and the rest of the code sees Instant.
public final class LegacyDateAdapter {

    private LegacyDateAdapter() {}

    // Date holds milliseconds: an Instant with finer precision is truncated (Date.from's contract), and
    // one outside Date's range throws IllegalArgumentException.
    public static Date toDate(Instant instant) {
        return Date.from(instant);
    }

    public static Instant toInstant(Date date) {
        return date.toInstant();
    }
}
```
<sub>Source: [labs/java-language/src/main/java/dev/interview/javalanguage/m07/ex1/LegacyDateAdapter.java](../labs/java-language/src/main/java/dev/interview/javalanguage/m07/ex1/LegacyDateAdapter.java)</sub>

`runOn` is the only branch in the class, and it is the policy itself. `ZonedDateTime`'s own rule for a gap is different: it shifts the local time "forwards by the length of the Gap" [Doc: Java 25 API, ZonedDateTime](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/ZonedDateTime.html), so `local.atZone(zone)` alone would run the job at 03:30, not 03:00. Both are valid policies; the criterion chose the earliest possible run, and the code states it instead of inheriting it.

**How each criterion is met** [Lab: BillingCalendarTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/ex1/BillingCalendarTest.java). Every `BillingCalendar` in the tests is built on `Clock.fixed(instant, UTC)` with the zone `Europe/Berlin`.
- (1) `Ex07.1 · (1) nextPeriodEnd adds one month and clamps to the last day of a shorter month`: 2026-01-31 → 2026-02-28, 2024-01-31 → 2024-02-29, 2024-02-29 → 2024-03-29, 2026-03-15 → 2026-04-15, 2026-12-31 → 2027-01-31. `Ex07.1 · (1) periods counted from the anchor return to the 31st; chained periods stick at the 28th`: from the anchor 2026-01-31, periods 1 to 4 end on 02-28, 03-31, 04-30, 05-31; feeding each result back into `nextPeriodEnd` gives 02-28, 03-28, 04-28, 05-28. The legacy `Calendar.add` has the same clamp ("add rule 2" adjusts the day of month when it cannot keep it [Src: JDK 25, java.util.Calendar](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/Calendar.java)), so the drift came from the chaining, not from the API.
- (2) `Ex07.1 · (2) on an ordinary day the next run is today's local time, or tomorrow's once it has passed`: on 2026-06-10, at 00:00Z the next run is 00:30Z (02:30+02:00), and at exactly 00:30Z it is the next day's 00:30Z. `Ex07.1 · (2) in the spring gap 02:30 does not exist: the run moves to 03:00, the first valid instant`: from 2026-03-28T12:00Z the next run is 2026-03-29T01:00Z, which is 03:00 in Berlin, while `ZonedDateTime.of(2026-03-29, 02:30, Berlin)` is 03:30. `Ex07.1 · (2) in the autumn overlap 02:30 happens twice: the job runs once, at the earlier offset`: from 2026-10-24T12:00Z the next run is 2026-10-25T00:30Z, at +02:00; asked at 01:30Z, the second 02:30 of that night, the answer is already 2026-10-26T01:30Z. `Ex07.1 · (2) a scheduler that follows nextRun through 2026 runs exactly once on each of the 365 days`: the simulated scheduler collects 365 runs, one per Berlin date, and the only one not at 02:30 local is 2026-03-29T01:00Z.
- (3) `Ex07.1 · (3) format and parse use uuuu-MM-dd and reject an impossible date`: `format(2026-02-08)` is `2026-02-08`, `parse("2024-02-29")` works, `parse("2026-02-30")` throws `DateTimeParseException` with "Invalid date 'FEBRUARY 30'", `parse("2026-02-29")` throws with "not a leap year", and `parse("2026-2-8")` throws. `Ex07.1 · (3) eight threads sharing the formatter all get the single-threaded results`: eight tasks wait on one latch, then each formats, parses and formats again the 1,461 dates of 2024–2027; every thread's list equals the single-threaded one. The test asserts that invariant, never an ordering or a duration (STYLE-GUIDE §7.5), and closes the pool with try-with-resources, since `ExecutorService.close()` (`@since 19`) shuts it down and waits for the tasks [Src: JDK 25, java.util.concurrent.ExecutorService](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ExecutorService.java).
- (4) [Lab: LegacyDateAdapterTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/ex1/LegacyDateAdapterTest.java). `Ex07.1 · (4) Instant -> Date -> Instant keeps a millisecond instant unchanged`: 2026-10-25T00:30:00.123Z comes back equal, and the `Date` holds the same epoch milliseconds. `Ex07.1 · (4) Date -> Instant -> Date keeps the same milliseconds, before and after 1970`: −86,400,001, 0 and 1,792,369,800,123 survive both ways. `Ex07.1 · (4) the adapter's limits: nanoseconds are truncated, and Instant.MAX does not fit in a Date`: `.123456789` comes back as `.123`, and `toDate(Instant.MAX)` throws `IllegalArgumentException`, both as `Date.from`'s documentation states [Src: JDK 25, java.util.Date](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/Date.java). "Without changing the instant" therefore holds for every instant a `Date` can represent, which is every value that came from a `Date`; an `Instant` from a `Clock` can carry finer precision, so a caller that needs the round trip exact truncates to milliseconds first.
- (5) `Ex07.1 · (5) Date, Calendar and SimpleDateFormat appear only in the adapter class` [Lab: BillingCalendarSourceTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/ex1/BillingCalendarSourceTest.java): the test lists the `.java` files of `m07/ex1` (not the `legacy` sub-package), expects exactly `BillingCalendar.java` and `LegacyDateAdapter.java`, strips comments, and finds the words `Date`, `Calendar`, `GregorianCalendar` or `SimpleDateFormat` in the adapter only (`LocalDate` does not match, because the pattern needs a word boundary).
- (6) `Ex07.1 · (6) every test builds its calendar on Clock.fixed, and nothing reads the system clock or zone` [Lab: BillingCalendarSourceTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/ex1/BillingCalendarSourceTest.java): in the two other test classes and the two solution files there is no `Clock.system`, `systemDefault`, `TimeZone`, `.now()`, `new Date()` or `Calendar.getInstance`, and every `new BillingCalendar(` in `BillingCalendarTest` is followed by `Clock.fixed(`. The source test leaves itself out, because its own patterns name the forbidden calls. A test that read the default zone would pass on a developer's laptop in Berlin and fail in a UTC container, which is the incident of [§9](#9-date-and-time-from-date-and-calendar-to-javatime); with no default read anywhere, the results cannot depend on the host.

**Alternative approach:** make the DST policy a parameter instead of a fixed rule: an enum such as `GapPolicy { AT_TRANSITION, SHIFT_BY_GAP, SKIP_DAY }` passed to the constructor, each constant implementing the conversion of one local date-time (the Strategy pattern, as an enum). `SHIFT_BY_GAP` is plain `atZone(zone)` (03:30), and `SKIP_DAY` returns no run for that date, which is what Spring's cron triggers do ([Q07.24](#q07-24)). **Trade-offs:** different jobs really do want different answers (a report wants the day's run at any time, a job that sends customer e-mails may prefer to skip a night rather than run at an unusual time), and the enum makes that choice visible in configuration; the price is three policies to test and document instead of one, and one more decision for every caller. For a single nightly billing job the fixed rule is simpler. A second alternative keeps the legacy class and only fixes the formatter with a `ThreadLocal<SimpleDateFormat>`, the usual Java 7 repair: it removes the sharing, but not the default zone, the lenient parsing or the untestable `new Date()`, so it fixes one of the four problems.

**Interviewer follow-ups.**
- *Customers are in many zones and each must be billed at 02:30 in their own.* `BillingCalendar` is immutable and takes the zone in its constructor, so create one per zone (or cache them in a `Map<ZoneId, BillingCalendar>`), and keep each customer's `ZoneId` with their account. The scheduler then holds one next run per zone, and each zone's rules decide its own gaps and overlaps: Berlin's change on 29 March does not move a run in another zone.
- *Two instances of the service run the job.* `nextRun` only computes an instant; it cannot stop two schedulers from acting on it. Make the charge idempotent per customer and business date, as [Q07.24](#q07-24)'s fix does, or let one instance hold a lock for the run. The same key also makes a retry after a crash safe.
- *Why not store the next run as an `Instant` for the whole year ahead?* Because the rules can change: offsets come from the JDK's tz database, and a government that changes its DST dates changes them only after the JDK is updated ([§9](#9-date-and-time-from-date-and-calendar-to-javatime)). Store the intent, local time plus `ZoneId`, and compute the next instant shortly before it is needed, as `nextRun` does on every call.
- *Why is `nextRun` "strictly after" now?* So that a scheduler that asks again at the moment the job fires gets the next day's run instead of the same one, which would run the job twice; the ordinary-day test pins this at exactly 00:30Z.

**Tests:** [BillingCalendarTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/ex1/BillingCalendarTest.java), [LegacyDateAdapterTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/ex1/LegacyDateAdapterTest.java), [BillingCalendarSourceTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/ex1/BillingCalendarSourceTest.java).

</details>

<a id="ex07-2"></a>
### Exercise 07.2 · An expression evaluator with sealed types and pattern `switch`

**Problem.** A pricing service lets analysts write formulas such as `base * qty + fee` or `-(discount + 5)`. A parser, out of scope here, turns each formula into a tree; your job is the three operations over that tree: evaluate it against a map of variables, simplify it, and print it back. Model the tree as an algebraic data type, a sealed interface `Expr` with five records, `Num(long)`, `Var(String)`, `Add(Expr, Expr)`, `Mul(Expr, Expr)` and `Neg(Expr)`, and write every operation as a pattern `switch`, the data-oriented style of [§3](#3-sealed-classes-and-interfaces) and [§5](#5-pattern-matching-for-switch-guards-dominance-null-and-exhaustiveness). The point of the style is a promise the code must keep: when someone adds a sixth kind of node, every operation that must handle it stops compiling, and none silently does something wrong.

**Constraints.** JDK only. The five records are nested in `Expr` and named in its `permits` clause. The operations live outside the records, in `Evaluator`, `Simplifier` and `Printer`, as static functions over immutable trees. Values are `long`, and arithmetic must never wrap around. No `default` in a `switch` over `Expr`, no `case Expr e`, and no `instanceof` chains. Parsing is not part of the exercise: the tests build trees with the record constructors.

**Acceptance criteria.**
- [ ] (1) `Evaluator.eval(expr, env)` evaluates with `Math.addExact`, `Math.multiplyExact` and an exact negation; an overflow becomes a domain `EvaluationException` with the `ArithmeticException` as its cause, and the message names the operation that overflowed.
- [ ] (2) `Simplifier.simplify` applies `x + 0 → x`, `x * 0 → 0`, `x * 1 → x` and `-(-x) → x`, with the constant on either side of `+` and `*`, using nested record patterns and guards, until a pass changes nothing.
- [ ] (3) No `switch` over `Expr` has a `default` or a `case Expr e` catch-all, asserted by reading the source; and a test that compiles a copy of the source with one more permitted record gets `compiler.err.not.exhaustive` at every `switch`.
- [ ] (4) An unknown variable throws `EvaluationException` naming it.
- [ ] (5) `Printer.show(expr)` prints with the fewest parentheses that keep the tree: `1 + 2 * x`, `(1 + 2) * x`, `-(a + b)`.
- [ ] (6) A `null` expression is rejected with a `NullPointerException` from `Objects.requireNonNull` at the public entry points, not from inside a `switch`.

<details><summary>Hint 1</summary>

For (2), simplify bottom-up: rebuild the node from its simplified children, then give the rebuilt node to one `switch` whose labels are the rules, such as `case Add(var left, Num(var value)) when value == 0 -> left`. That `switch` still needs a label for "no rule applies", and criterion (3) forbids both `default` and `case Expr e`. What can you write that covers every kind today and stops covering `Expr` when a sixth kind appears? [§4](#4-pattern-matching-instanceof-record-patterns-and-unnamed-patterns) has the piece you need.

</details>

<details><summary>Hint 2</summary>

For (5), give each kind a precedence number (`+` lowest, then `*`, then unary minus, then numbers and variables) and give each operand position the precedence it needs. Wrap an operand in parentheses only when it binds more loosely than its position needs. Then ask what the right operand of `+` needs, if `a + (b + c)` and `(a + b) + c` are to print differently.

</details>

<details><summary>Worked solution</summary>

**Approach.** Put the shape of the data in one type, and every operation in one `switch` per question it asks of the data.
1. **The type.** `Expr` names its five records in `permits`, so the compiler knows the full list ([§3](#3-sealed-classes-and-interfaces)); a record class is implicitly `final` [Doc: JLS 25 §8.10](https://docs.oracle.com/javase/specs/jls/se25/html/jls-8.html#jls-8.10), so the hierarchy ends there. The compact constructors reject `null` components, so a tree that exists never contains a `null`, and the only `null` an operation can meet is the one a caller passes in.
2. **Evaluation.** One `switch` deconstructs each node with a record pattern ([§4](#4-pattern-matching-instanceof-record-patterns-and-unnamed-patterns)) and evaluates the children first. Every arithmetic step goes through one helper, `exact`, which calls the `Math` method and turns its `ArithmeticException` into an `EvaluationException` that names the node. Negation is `Math.subtractExact(0, x)`, which, like `Math.negateExact`, overflows only for `Long.MIN_VALUE` [Src: JDK 25, java.lang.Math](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Math.java), so the three operations share one helper.
3. **Simplification.** `pass` rebuilds the tree bottom-up and gives each rebuilt node to `rewrite`, a `switch` of guarded nested record patterns. A guarded label dominates nothing ([§5](#5-pattern-matching-for-switch-guards-dominance-null-and-exhaustiveness)), so the rules can be listed in any order; where two apply to the same node, as in `0 * 1`, both give `0`. The last label is `case Num _, Var _, Add _, Mul _, Neg _ -> expr`: several patterns in one label are allowed only because they are unnamed ([§5](#5-pattern-matching-for-switch-guards-dominance-null-and-exhaustiveness)). Today that label covers `Expr` exactly as a `default` would; tomorrow, with a sixth record, it no longer does, and that is the difference criterion (3) tests. `simplify` repeats `pass` until the result `equals` its input, which for records compares the components ([02 §6](02-java-equality-immutability-records.md#6-records)), and so the whole tree. The loop ends, because every rule returns a part of its input or the constant `0`, so each change makes the tree smaller.
4. **Printing.** Four precedence levels: sum, product, unary, atom. `+` and `*` group to the left, so a left operand needs its operator's own level and a right operand needs one more, which keeps `a + (b + c)`, a different tree from `a + b + c`, and a different computation when overflow is checked. A negative literal prints with a minus sign, so it ranks as unary, not as an atom: `-(-5)`, never `--5`.
5. **`null`.** Each public entry point calls `Objects.requireNonNull(expr, "expr")` before any `switch` runs. A pattern `switch` with no `case null` has its own check, also compiled as a call to `Objects.requireNonNull`, but without a message ([§5](#5-pattern-matching-for-switch-guards-dominance-null-and-exhaustiveness)), so a caller's mistake would show up as an anonymous failure deep inside the evaluator. The explicit check names the parameter and fails at the boundary.

```java
package dev.interview.javalanguage.m07.ex2;

import java.util.Objects;

// An arithmetic expression as an algebraic data type: the sealed interface is the sum ("one of these five"),
// each record a product ("these fields"). The permits list is the closed set every switch below must cover.
public sealed interface Expr permits Expr.Num, Expr.Var, Expr.Add, Expr.Mul, Expr.Neg {

    record Num(long value) implements Expr {}

    record Var(String name) implements Expr {
        public Var {
            Objects.requireNonNull(name, "name");
        }
    }

    record Add(Expr left, Expr right) implements Expr {
        public Add {
            Objects.requireNonNull(left, "left");
            Objects.requireNonNull(right, "right");
        }
    }

    record Mul(Expr left, Expr right) implements Expr {
        public Mul {
            Objects.requireNonNull(left, "left");
            Objects.requireNonNull(right, "right");
        }
    }

    record Neg(Expr operand) implements Expr {
        public Neg {
            Objects.requireNonNull(operand, "operand");
        }
    }
}
```
<sub>Source: [labs/java-language/src/main/java/dev/interview/javalanguage/m07/ex2/Expr.java](../labs/java-language/src/main/java/dev/interview/javalanguage/m07/ex2/Expr.java)</sub>

```java
package dev.interview.javalanguage.m07.ex2;

import dev.interview.javalanguage.m07.ex2.Expr.Add;
import dev.interview.javalanguage.m07.ex2.Expr.Mul;
import dev.interview.javalanguage.m07.ex2.Expr.Neg;
import dev.interview.javalanguage.m07.ex2.Expr.Num;
import dev.interview.javalanguage.m07.ex2.Expr.Var;
import java.util.Map;
import java.util.Objects;
import java.util.function.LongBinaryOperator;

// Evaluates an expression over long values with exact arithmetic: an overflow is an error, never a wrapped result.
public final class Evaluator {

    private Evaluator() {}

    public static long eval(Expr expr, Map<String, Long> env) {
        Objects.requireNonNull(expr, "expr");
        Objects.requireNonNull(env, "env");
        return evaluate(expr, env);
    }

    // No default: adding a sixth record to Expr makes this switch a compile error (not.exhaustive).
    private static long evaluate(Expr expr, Map<String, Long> env) {
        return switch (expr) {
            case Num(var value) -> value;
            case Var(var name) -> lookup(name, env);
            case Add(var left, var right) -> exact(expr, Math::addExact, evaluate(left, env), evaluate(right, env));
            case Mul(var left, var right) ->
                exact(expr, Math::multiplyExact, evaluate(left, env), evaluate(right, env));
            // -x is 0 - x, which overflows exactly when x is Long.MIN_VALUE, as Math.negateExact does.
            case Neg(var operand) -> exact(expr, Math::subtractExact, 0, evaluate(operand, env));
        };
    }

    private static long lookup(String name, Map<String, Long> env) {
        Long value = env.get(name);
        if (value == null) {
            throw EvaluationException.unknownVariable(name);
        }
        return value;
    }

    private static long exact(Expr at, LongBinaryOperator operation, long left, long right) {
        try {
            return operation.applyAsLong(left, right);
        } catch (ArithmeticException overflow) {
            throw EvaluationException.overflow(at, overflow);
        }
    }
}
```
<sub>Source: [labs/java-language/src/main/java/dev/interview/javalanguage/m07/ex2/Evaluator.java](../labs/java-language/src/main/java/dev/interview/javalanguage/m07/ex2/Evaluator.java)</sub>

```java
package dev.interview.javalanguage.m07.ex2;

// The evaluator's domain failure: callers catch this one type, and an arithmetic overflow keeps
// its ArithmeticException as the cause instead of leaking it as the exception callers must know.
public final class EvaluationException extends RuntimeException {

    private EvaluationException(String message, Throwable cause) {
        super(message, cause);
    }

    static EvaluationException unknownVariable(String name) {
        return new EvaluationException("unknown variable '" + name + "'", null);
    }

    static EvaluationException overflow(Expr at, ArithmeticException cause) {
        return new EvaluationException("long overflow in " + Printer.show(at), cause);
    }
}
```
<sub>Source: [labs/java-language/src/main/java/dev/interview/javalanguage/m07/ex2/EvaluationException.java](../labs/java-language/src/main/java/dev/interview/javalanguage/m07/ex2/EvaluationException.java)</sub>

```java
package dev.interview.javalanguage.m07.ex2;

import dev.interview.javalanguage.m07.ex2.Expr.Add;
import dev.interview.javalanguage.m07.ex2.Expr.Mul;
import dev.interview.javalanguage.m07.ex2.Expr.Neg;
import dev.interview.javalanguage.m07.ex2.Expr.Num;
import dev.interview.javalanguage.m07.ex2.Expr.Var;
import java.util.Objects;

// Algebraic simplification: x + 0 -> x, x * 0 -> 0, x * 1 -> x, -(-x) -> x (each with the constant on either
// side of + and *), repeated until a pass changes nothing. Equality is the records' structural equals.
public final class Simplifier {

    private static final Num ZERO = new Num(0);

    private Simplifier() {}

    public static Expr simplify(Expr expr) {
        Objects.requireNonNull(expr, "expr");
        Expr current = expr;
        Expr next = pass(current);
        while (!next.equals(current)) {
            current = next;
            next = pass(current);
        }
        return next;
    }

    // One bottom-up pass: simplify the children, rebuild the node, then try the rules on the new node.
    private static Expr pass(Expr expr) {
        return switch (expr) {
            case Num num -> num;
            case Var variable -> variable;
            case Add(var left, var right) -> rewrite(new Add(pass(left), pass(right)));
            case Mul(var left, var right) -> rewrite(new Mul(pass(left), pass(right)));
            case Neg(var operand) -> rewrite(new Neg(pass(operand)));
        };
    }

    // Guarded nested record patterns first, in any order among themselves (a guard dominates nothing); the last
    // label names the five kinds instead of being a default, so a sixth kind still fails to compile here.
    private static Expr rewrite(Expr expr) {
        return switch (expr) {
            case Add(var left, Num(var value)) when value == 0 -> left;
            case Add(Num(var value), var right) when value == 0 -> right;
            case Mul(var _, Num(var value)) when value == 0 -> ZERO;
            case Mul(Num(var value), var _) when value == 0 -> ZERO;
            case Mul(var left, Num(var value)) when value == 1 -> left;
            case Mul(Num(var value), var right) when value == 1 -> right;
            case Neg(Neg(var inner)) -> inner;
            case Num _, Var _, Add _, Mul _, Neg _ -> expr;
        };
    }
}
```
<sub>Source: [labs/java-language/src/main/java/dev/interview/javalanguage/m07/ex2/Simplifier.java](../labs/java-language/src/main/java/dev/interview/javalanguage/m07/ex2/Simplifier.java)</sub>

```java
package dev.interview.javalanguage.m07.ex2;

import dev.interview.javalanguage.m07.ex2.Expr.Add;
import dev.interview.javalanguage.m07.ex2.Expr.Mul;
import dev.interview.javalanguage.m07.ex2.Expr.Neg;
import dev.interview.javalanguage.m07.ex2.Expr.Num;
import dev.interview.javalanguage.m07.ex2.Expr.Var;
import java.util.Objects;

// Prints an expression with the fewest parentheses that keep its tree: an operand is wrapped only when it binds
// more loosely than its position needs. + and * group to the left, so a right operand of the same operator is
// wrapped: a + (b + c) stays different from (a + b) + c, which matters with overflow checks.
public final class Printer {

    private static final int SUM = 1;
    private static final int PRODUCT = 2;
    private static final int UNARY = 3;
    private static final int ATOM = 4;

    private Printer() {}

    public static String show(Expr expr) {
        Objects.requireNonNull(expr, "expr");
        return render(expr);
    }

    private static String render(Expr expr) {
        return switch (expr) {
            case Num(var value) -> Long.toString(value);
            case Var(var name) -> name;
            case Add(var left, var right) -> operand(left, SUM) + " + " + operand(right, PRODUCT);
            case Mul(var left, var right) -> operand(left, PRODUCT) + " * " + operand(right, UNARY);
            case Neg(var inner) -> "-" + operand(inner, ATOM);
        };
    }

    private static String operand(Expr expr, int needed) {
        String text = render(expr);
        return precedence(expr) >= needed ? text : "(" + text + ")";
    }

    // A negative literal prints with a leading minus, so it binds like a negation, not like an atom.
    private static int precedence(Expr expr) {
        return switch (expr) {
            case Add _ -> SUM;
            case Mul _ -> PRODUCT;
            case Neg _ -> UNARY;
            case Num(var value) when value < 0 -> UNARY;
            case Num _, Var _ -> ATOM;
        };
    }
}
```
<sub>Source: [labs/java-language/src/main/java/dev/interview/javalanguage/m07/ex2/Printer.java](../labs/java-language/src/main/java/dev/interview/javalanguage/m07/ex2/Printer.java)</sub>

Every `switch` here is a `switch` expression whose labels name record types, so the compiler checks each one against the `permits` list. The one place that looks like a catch-all, the last label of `rewrite`, is a list of the five kinds. `EvaluationException` has a private constructor and two package-private factories, so every message is built in one place and callers outside the package can catch the type but not invent new causes for it.

**How each criterion is met.** The tests build trees with the static factories of `ExprFixtures` (`num`, `v`, `add`, `mul`, `neg`).
- (1) [Lab: EvaluatorTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/ex2/EvaluatorTest.java). `Ex07.2 · (1) eval computes sums, products and negations over the environment`: with `x = 4`, `a = 10`, `b = -3`, `1 + 2 * x` is 9, `(1 + 2) * x` is 12, `-(a + b)` is -7, `-MAX_VALUE` evaluates, and `MAX_VALUE + MIN_VALUE` is -1 (exact arithmetic rejects only results that do not fit). `Ex07.2 · (1) an overflow in +, * or unary - is an EvaluationException with the ArithmeticException as cause`: `MAX_VALUE + 1` fails with "long overflow in 9223372036854775807 + 1" and a cause whose message is `Math`'s "long overflow"; the product and `-(-9223372036854775808)` fail the same way. `Ex07.2 · (1) the exception names the innermost operation that overflowed, not the whole expression`: in `1 + MAX_VALUE * 2` the message names `9223372036854775807 * 2`, because the product throws before the sum is attempted and the sum's handler never sees an `ArithmeticException`.
- (2) [Lab: SimplifierTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/ex2/SimplifierTest.java). `Ex07.2 · (2) each rule fires with the constant on either side`: the seven rewrites, each from its smallest tree. `Ex07.2 · (2) guards that fail leave the node alone: x + 1, x * 2, -x and constants are unchanged`. `Ex07.2 · (2) rules apply at every depth and combine until nothing changes`: `-(-((x + 0) * 1))` becomes `x`; `y * 0 + z` becomes `z`, where the outer rule can fire only after the inner one has produced the `0`; `-(-(-x))` becomes `-x`. `Ex07.2 · (2) the result is a fixed point, and keeps the value wherever the original has one`: for four mixed trees, simplifying twice gives the same tree, and both trees evaluate to the same number. `Ex07.2 · (2) the rules can remove an error: y * 0 and -(-MIN_VALUE) fail to evaluate, their results do not`: the honest limit of these rules, taken up in the follow-ups.
- (3) [Lab: ExprSourceTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/ex2/ExprSourceTest.java). `Ex07.2 · (3) no switch has a default, and no case label is a catch-all for Expr`: the test reads the five source files without comments, finds no `default`, finds no `case` label that mentions `Expr`, and counts five `switch`es. `Ex07.2 · (3) a copy with one more permitted record fails with not.exhaustive at every switch`: the unchanged copy compiles; the copy with `record Pow(Expr base, Expr exponent)` added to `Expr` and to its `permits` list fails, and every error is `compiler.err.not.exhaustive`. With `javac`'s default options, though, the errors come from one class only: after the first error, `javac` stops the later phases for the remaining classes, because its default for `should-stop.ifError` is `INIT` [Src: JDK 25, com.sun.tools.javac.main.JavaCompiler](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.compiler/share/classes/com/sun/tools/javac/main/JavaCompiler.java), and the `not.exhaustive` errors are reported by the flow-analysis phase [Src: JDK 25, com.sun.tools.javac.comp.Flow](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.compiler/share/classes/com/sun/tools/javac/comp/Flow.java). On the command line, `javac` reported only `Evaluator.java`'s `switch` (observed 2026-12-01 in the session scratchpad). The test then passes the internal option `-XDshould-stop.ifError=FLOW`, which is not a supported flag, only a way for the lab to see every class: all five `switch`es fail, one in `Evaluator.java`, two in `Simplifier.java`, two in `Printer.java`. In a real build, expect the broken `switch`es to appear in rounds, one class at a time, as you fix them.
- (4) `Ex07.2 · (4) an unknown variable throws EvaluationException naming it, wherever it is in the tree` [Lab: EvaluatorTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/ex2/EvaluatorTest.java): "unknown variable 'rate'" with no cause, and "unknown variable 'y'" from inside `x + -(2 * y)`.
- (5) [Lab: PrinterTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/ex2/PrinterTest.java). `Ex07.2 · (5) show prints 1 + 2 * x, (1 + 2) * x and -(a + b)`. `Ex07.2 · (5) left-grouped chains need no parentheses; a right operand of the same operator does`: `a + b + c` and `a + (b + c)`, `a * b * c` and `a * (b * c)`, `a * b + c * d`, `(a + b) * (c + d)`. `Ex07.2 · (5) negation binds tightest: -x * y, -(x * y), -(-x), and negative literals`: also `x * -5`, `-(-5)` and `x + -y`.
- (6) [Lab: NullRejectionTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/ex2/NullRejectionTest.java). `Ex07.2 · (6) eval, simplify and show reject null with requireNonNull naming the parameter`: each `NullPointerException` has the message `expr` (or `env`), its top frame is `java.util.Objects.requireNonNull`, and the next frame is the public method. `Ex07.2 · (6) the record constructors reject null components, so no tree can hold a null`: messages `left`, `right`, `operand`, `name`, thrown from the constructors. `Ex07.2 · (6) without the entry check, the switch's own null check fails with no message`: calling the private `evaluate` reflectively with `null` gives a `NullPointerException` whose message is `null`, from `requireNonNull` called by `evaluate`: the anonymous failure of [§5](#5-pattern-matching-for-switch-guards-dominance-null-and-exhaustiveness)'s production scenario, which the entry check replaces.

**Alternative approach:** put the operations on the data instead: declare `long eval(Map<String, Long> env)`, `Expr simplify()` and `String show()` in `Expr` and implement them in each record (the Interpreter pattern), or keep the records plain and add a Visitor with one `visit` method per kind. **Trade-offs:** this is the expression problem in its two forms ([Q07.08](#q07-08)). With methods on the records, a new kind is one new class, and a new operation edits every record; with the `switch`es, a new operation is one new function, and a new kind breaks every `switch` that must handle it, which the compiler lists for you. For a closed grammar whose operations keep growing (type checking, constant folding, SQL rendering), the `switch` side wins. A Visitor gives the same compile-time completeness on Java versions before 21, at the price of `accept`/`visit` boilerplate in every class; and it matches one level at a time, so a rule such as `-(-x)` needs a nested check inside `visitNeg` that a nested record pattern states in one line. Methods on the records remain the better choice when outside code must add kinds, for example plugins that contribute their own functions.

**Interviewer follow-ups.**
- *Add subtraction and division.* Add `Sub` and `Div` records and list them in `permits`. The build now fails at every `switch` (class by class, as criterion (3) showed); each failure is a decision to make, not a crash to find in production. Division adds a new error: a zero divisor, and `MIN_VALUE / -1`, which `Math.divideExact` (Java 18, [Q07.21](#q07-21)) turns into an `ArithmeticException` that the existing `exact` helper already translates. A zero divisor gets its own `EvaluationException` factory, so its message does not say "overflow".
- *Is `simplify` safe to run before `eval`?* Not with these rules. The last `SimplifierTest` case shows that `y * 0` without `y`, and `-(-MIN_VALUE)`, fail to evaluate while their simplified forms evaluate to `0` and `MIN_VALUE`. Either accept it and document that simplification can turn an error into a value, or restrict the dangerous rules: apply `x * 0 → 0` only when `x` has no variables and evaluates without error, and drop `-(-x) → x` for `x = MIN_VALUE`.
- *A formula arrives as a chain of 100,000 additions.* Every operation here recurses once per level of the tree, and so does the records' `equals` in `simplify`'s loop. A thread that needs more stack than it has gets a `StackOverflowError` [Doc: JVMS 25 §2.5.2](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5.2). Reject trees deeper than a limit when parsing (the cheap, usual answer for input from users), or rewrite the operations with an explicit stack.
- *Why static functions in three classes and not an `ExpressionService`?* They have no state and no dependencies to inject, so nothing is gained by an instance, and each class answers one question. If evaluation later needs collaborators (a function registry, a clock for `now()`), make `Evaluator` an instance with those as constructor arguments; the `switch` does not change.

**Tests:** [EvaluatorTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/ex2/EvaluatorTest.java), [SimplifierTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/ex2/SimplifierTest.java), [ExprSourceTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/ex2/ExprSourceTest.java), [PrinterTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/ex2/PrinterTest.java), [NullRejectionTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/ex2/NullRejectionTest.java).

</details>

<a id="ex07-3"></a>
### Exercise 07.3 · A modular plugin host

**Problem.** An order service lets other teams ship checks as plugins: the fraud team ships a spending limit, the compliance team ships a blocklist. Each plugin is a directory of modules dropped next to the service. At start-up the service must find the plugins, then run every check on each order, and show a plugin's configuration on an admin page. The class-path version of this system had two incidents: one plugin called into another plugin's internal classes, and two plugins that bundle different versions of the same formatting library both got whichever version came first on the class path. Build the host on the module system so that neither can happen, and so that a broken plugin directory stops the start-up with a message that says what is wrong.

The pieces:
- module `app.model`: the records `Order(String id, long amountCents)` and `Verdict(String plugin, boolean accepted, String reason)`;
- module `app.api`: the service interface `Plugin`, with `String name()` and `Verdict check(Order order)`;
- module `app.host`: the host you write;
- two plugins, given: `plugin.limit` rejects orders over 500.00 and keeps its limit in a private field; `plugin.blocklist` rejects blocked order IDs, and its provider class lives in an internal package. Each bundles its own version of the helper module `text.format`: version 1.0 prints `EUR 120.00`, version 2.0 prints `120.00 EUR`.

**Constraints.** JDK only. The host never names a plugin's classes in its code. The host's code is plain Java in the lab's `src/main` (packages `…m07.ex3.model`, `.api` and `.host`), and the tests compile those same files into the three modules, with the `module-info.java` files from `src/test/resources/m07/ex3/host`: a `module-info.java` in the lab's own `src/main` would turn the whole lab into a module, which is also why [§7](#7-the-module-system-jpms)'s shop lives in test resources. Plugins and helpers are module sources under `src/test/resources/m07/ex3`, compiled by the tests with `m07.support.ModuleWorkspace`, one output directory per plugin.

**Acceptance criteria.**
- [ ] (1) The host finds plugins with `ServiceLoader` (`uses` in `app.host`, `provides … with` in each plugin), loads each plugin directory into its own child `ModuleLayer` of the host's layer, and lists and runs the plugins ordered by module name, whatever the order of the directories.
- [ ] (2) A plugin's internal package is not exported: `app.host` cannot compile against it (diagnostic key), even when it `requires` the plugin, and cannot reflect on the provider class in it (`InaccessibleObjectException` from `setAccessible`, `IllegalAccessException` from a reflective call), while it can still call the provider through `Plugin`.
- [ ] (3) `plugin.limit` opens its package to `app.host` only (`opens … to app.host`): the host reads the private limit with `setAccessible`, and the same inspector code outside `app.host` is refused.
- [ ] (4) The two plugins load side by side with different versions of `text.format`, and each runs against the version in its own directory.
- [ ] (5) `app.api` requires `app.model` `transitive`, so plugins compile against `Order` and `Verdict` without naming `app.model`; with a plain `requires`, neither plugin compiles.
- [ ] (6) A plugin directory the module system rejects (a split package, a missing module) fails the load with a domain `PluginLoadException` that names the directory and keeps the module system's exception as its cause.

<details><summary>Hint 1</summary>

For (1) and (4), ask what a layer is a set of. A configuration holds one module per name, so where can two modules called `text.format` exist at the same time? And which `ServiceLoader.load` overload sees modules in a layer the host created itself? [§7](#7-the-module-system-jpms) found that one of them sees nothing.

</details>

<details><summary>Hint 2</summary>

For (3), `setAccessible` looks at the module of the class that calls it. Write the field-reading code once and run it in two places: inside `app.host`, and from the test's class path. For (5), write `import module app.api;` in one plugin ([§6](#6-java-25-language-additions-module-import-declarations)) and ask which types it brings in, and why.

</details>

<details><summary>Worked solution</summary>

**Approach.** The module declarations say who may see what; a generic `PluginHost<S>` turns directories into layers and layers into service instances; `OrderChecks` is the application on top of it.
1. **Declarations.** `app.api` declares `requires transitive app.model`, because `Plugin`'s methods take an `Order` and return a `Verdict`. `app.host` declares `requires transitive app.api` for the same reason (its public methods use those types), exports only its own package, and declares `uses` for `Plugin`. Each plugin requires `app.api` and its helper and declares `provides … with` for its class. Neither plugin exports anything; `plugin.limit` adds `opens plugin.limit to app.host`.
2. **One layer per plugin directory.** `PluginHost.defineLayer` makes every module in the directory a root and resolves the roots with the host layer's configuration as the parent, so `app.api` and `app.model` come from the host's layer and the plugin's own modules from its directory [Doc: Java 25 API, Configuration](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/module/Configuration.html). It then defines all of them to one new class loader whose parent is the host's loader. Because each plugin gets its own configuration and its own loader, two modules named `text.format` can exist at once, with two `Formats` classes.
3. **Finding the plugins.** `ServiceLoader.load(layer, Plugin.class)` locates providers in the layer and its ancestors, and does not look in unnamed modules [Doc: Java 25 API, ServiceLoader.load(ModuleLayer, Class)](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/ServiceLoader.html#load(java.lang.ModuleLayer,java.lang.Class)). The calling module must declare `uses` for the service ([§7](#7-the-module-system-jpms)), which is why that line is in `app.host`, the module whose code makes the call. `PluginHost` keeps only the providers whose module is in the new layer, so a provider in a shared ancestor would not be loaded once per directory. The provider's package does not have to be exported, because `ServiceLoader` instantiates the class itself, and the Javadoc recommends not exporting it [Doc: Java 25 API, ServiceLoader](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/ServiceLoader.html).
4. **Order.** The same Javadoc states that the ordering of modules in a layer is not defined, and directories arrive in whatever order a listing or a configuration file gives. So `load` sorts by module name, then by provider class name, and the order no longer depends on the deployment.
5. **Failures.** `Configuration.resolve` throws `FindException` when a module is missing and `ResolutionException` when a consistency check fails [Doc: Java 25 API, Configuration](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/module/Configuration.html); defining a layer with one class loader throws `LayerInstantiationException` when, among other reasons, two modules in the configuration have the same package [Doc: Java 25 API, ModuleLayer.defineModulesWithOneLoader](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ModuleLayer.html#defineModulesWithOneLoader(java.lang.module.Configuration,java.util.List,java.lang.ClassLoader)). `defineLayer` catches the three and throws a `PluginLoadException` that names the directory and keeps the original as its cause, because the cause's message names the module or package, which is what the operator must fix.
6. **Settings.** `ConfigInspector.privateFields` reads every instance field with `setAccessible(true)`, as a JSON mapper does ([§7](#7-the-module-system-jpms)'s `FieldMapper`). Whether that works depends on the module the inspector's class is in, not on who calls it.

The declarations first. `app.model` is two lines (`module app.model { exports dev.interview.javalanguage.m07.ex3.model; }`); the other two host modules carry the decisions:

```java
module app.api {
    requires transitive app.model; // Plugin's methods take Order and return Verdict, so readers of app.api need them

    exports dev.interview.javalanguage.m07.ex3.api;
}
```
<sub>Source: [labs/java-language/src/test/resources/m07/ex3/host/app.api/module-info.java](../labs/java-language/src/test/resources/m07/ex3/host/app.api/module-info.java)</sub>

```java
module app.host {
    requires transitive app.api; // OrderChecks' public methods use Plugin, Order and Verdict

    exports dev.interview.javalanguage.m07.ex3.host;

    uses dev.interview.javalanguage.m07.ex3.api.Plugin; // without it, ServiceLoader.load(layer, Plugin.class) throws ServiceConfigurationError
}
```
<sub>Source: [labs/java-language/src/test/resources/m07/ex3/host/app.host/module-info.java](../labs/java-language/src/test/resources/m07/ex3/host/app.host/module-info.java)</sub>

The two given plugins, which differ on purpose:

```java
module plugin.limit {
    requires app.api; // no "requires app.model": app.api passes it on
    requires text.format; // version 2.0, bundled in this plugin's directory

    provides dev.interview.javalanguage.m07.ex3.api.Plugin with plugin.limit.LimitCheck;

    opens plugin.limit to app.host; // deep reflection for the host only; nothing is exported
}
```
<sub>Source: [labs/java-language/src/test/resources/m07/ex3/plugins/limit/plugin.limit/module-info.java](../labs/java-language/src/test/resources/m07/ex3/plugins/limit/plugin.limit/module-info.java)</sub>

```java
package plugin.limit;

import module app.api; // Plugin, plus Order and Verdict from app.model, which app.api requires transitively

import text.format.Formats;

public final class LimitCheck implements Plugin {

    private final long limitCents = 50_000;

    @Override
    public String name() {
        return "limit";
    }

    @Override
    public Verdict check(Order order) {
        boolean accepted = order.amountCents() <= limitCents;
        return new Verdict(name(), accepted, (accepted ? "within " : "over ") + Formats.money(limitCents));
    }
}
```
<sub>Source: [labs/java-language/src/test/resources/m07/ex3/plugins/limit/plugin.limit/plugin/limit/LimitCheck.java](../labs/java-language/src/test/resources/m07/ex3/plugins/limit/plugin.limit/plugin/limit/LimitCheck.java)</sub>

```java
module plugin.blocklist {
    requires app.api;
    requires text.format; // version 1.0, bundled in this plugin's directory

    // The provider's package is neither exported nor opened: ServiceLoader instantiates it anyway.
    provides dev.interview.javalanguage.m07.ex3.api.Plugin with plugin.blocklist.internal.BlocklistCheck;
}
```
<sub>Source: [labs/java-language/src/test/resources/m07/ex3/plugins/blocklist/plugin.blocklist/module-info.java](../labs/java-language/src/test/resources/m07/ex3/plugins/blocklist/plugin.blocklist/module-info.java)</sub>

`LimitCheck` uses a module import ([§6](#6-java-25-language-additions-module-import-declarations)): `import module app.api;` brings in `Plugin`, and also `Order` and `Verdict`, because a module import follows `requires transitive` edges. `BlocklistCheck` (in `plugin.blocklist.internal`) imports the three types by name. Then the host:

```java
package dev.interview.javalanguage.m07.ex3.host;

import java.lang.module.Configuration;
import java.lang.module.FindException;
import java.lang.module.ModuleFinder;
import java.lang.module.ResolutionException;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

// Loads each plugin directory into its own child layer of the parent layer and finds the service providers in it.
// One layer per directory keeps plugins' private dependencies apart, so two plugins may bundle two versions of
// the same helper module. Every failure to build a layer becomes a PluginLoadException naming the directory.
public final class PluginHost<S> {

    private final ModuleLayer parent;
    private final Class<S> service;

    public PluginHost(ModuleLayer parent, Class<S> service) {
        this.parent = parent;
        this.service = service;
    }

    // All plugins of all directories, ordered by module name, then provider class: never by directory order.
    public List<LoadedPlugin<S>> load(List<Path> pluginDirectories) {
        Comparator<LoadedPlugin<S>> order = Comparator.comparing(LoadedPlugin::module);
        return pluginDirectories.stream()
                .flatMap(directory -> providers(defineLayer(directory)))
                .sorted(order.thenComparing(
                        plugin -> plugin.instance().getClass().getName()))
                .toList();
    }

    // Every module in the directory is a root, resolved against the parent's configuration, and all of them
    // are defined to one new class loader.
    private ModuleLayer defineLayer(Path directory) {
        try {
            ModuleFinder finder = ModuleFinder.of(directory);
            Configuration configuration = parent.configuration().resolve(finder, ModuleFinder.of(), roots(finder));
            return parent.defineModulesWithOneLoader(configuration, PluginHost.class.getClassLoader());
        } catch (FindException | ResolutionException | LayerInstantiationException e) {
            throw new PluginLoadException(directory, e);
        }
    }

    private static Set<String> roots(ModuleFinder finder) {
        return finder.findAll().stream()
                .map(reference -> reference.descriptor().name())
                .collect(Collectors.toSet());
    }

    // ServiceLoader searches the layer and its ancestors; keeping this layer's providers only means a provider
    // in a shared ancestor is not loaded once per plugin directory.
    private Stream<LoadedPlugin<S>> providers(ModuleLayer layer) {
        return ServiceLoader.load(layer, service).stream()
                .filter(provider -> provider.type().getModule().getLayer() == layer)
                .map(provider -> new LoadedPlugin<>(provider.type().getModule().getName(), provider.get(), layer));
    }
}
```
<sub>Source: [labs/java-language/src/main/java/dev/interview/javalanguage/m07/ex3/host/PluginHost.java](../labs/java-language/src/main/java/dev/interview/javalanguage/m07/ex3/host/PluginHost.java)</sub>

```java
package dev.interview.javalanguage.m07.ex3.host;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.LinkedHashMap;
import java.util.Map;

// Reads an object's private instance fields, the way a framework does. setAccessible succeeds only if the
// object's package is open to the module this class is in: the same code works in app.host and fails elsewhere.
public final class ConfigInspector {

    private ConfigInspector() {}

    public static Map<String, Object> privateFields(Object target) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (Field field : target.getClass().getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers())) {
                field.setAccessible(true); // InaccessibleObjectException if the package is not open to us
                values.put(field.getName(), read(field, target));
            }
        }
        return values;
    }

    private static Object read(Field field, Object target) {
        try {
            return field.get(target);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("accessible field could not be read: " + field, e);
        }
    }
}
```
<sub>Source: [labs/java-language/src/main/java/dev/interview/javalanguage/m07/ex3/host/ConfigInspector.java](../labs/java-language/src/main/java/dev/interview/javalanguage/m07/ex3/host/ConfigInspector.java)</sub>

```java
package dev.interview.javalanguage.m07.ex3.host;

import dev.interview.javalanguage.m07.ex3.api.Plugin;
import dev.interview.javalanguage.m07.ex3.model.Order;
import dev.interview.javalanguage.m07.ex3.model.Verdict;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;

// The host application: loads order-check plugins in layers below its own, runs them in a stable order, and shows
// a plugin's private settings when the plugin opened its package to the host.
public final class OrderChecks {

    private final List<LoadedPlugin<Plugin>> plugins;

    private OrderChecks(List<LoadedPlugin<Plugin>> plugins) {
        this.plugins = plugins;
    }

    public static OrderChecks load(List<Path> pluginDirectories) {
        // Inside a layer the host's module knows its layer; on the class path getLayer() is null.
        ModuleLayer hostLayer =
                Objects.requireNonNullElse(OrderChecks.class.getModule().getLayer(), ModuleLayer.boot());
        return new OrderChecks(new PluginHost<>(hostLayer, Plugin.class).load(pluginDirectories));
    }

    public List<String> modules() {
        return plugins.stream().map(LoadedPlugin::module).toList();
    }

    public List<LoadedPlugin<Plugin>> plugins() {
        return plugins;
    }

    public List<Verdict> check(Order order) {
        return plugins.stream().map(plugin -> plugin.instance().check(order)).toList();
    }

    public Map<String, Object> settings(String module) {
        return ConfigInspector.privateFields(find(module).instance());
    }

    private LoadedPlugin<Plugin> find(String module) {
        return plugins.stream()
                .filter(plugin -> plugin.module().equals(module))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("no plugin module " + module));
    }
}
```
<sub>Source: [labs/java-language/src/main/java/dev/interview/javalanguage/m07/ex3/host/OrderChecks.java](../labs/java-language/src/main/java/dev/interview/javalanguage/m07/ex3/host/OrderChecks.java)</sub>

`LoadedPlugin<S>(String module, S instance, ModuleLayer layer)` is a record, and `PluginLoadException` is an unchecked exception with a `directory()` accessor [Lab: PluginLoadException](../labs/java-language/src/main/java/dev/interview/javalanguage/m07/ex3/host/PluginLoadException.java). `PluginHost` knows nothing about orders: it is generic in the service type, so a second kind of plugin needs a second `PluginHost`, not a second copy of the layer code. `OrderChecks` is a Facade over it for the rest of the application.

**How each criterion is met.** The tests build everything through the test helper `PluginLab`: it copies the host's sources from `src/main` into a `ModuleWorkspace` next to the `module-info.java` files, compiles the three host modules and loads them in a layer over the boot layer, compiles each plugin into `plugins/<name>` after the helper version it bundles (with `--module-version 1.0` or `2.0`), and calls the host through reflection, because the host's classes in that layer are not the classes on the test's class path [Lab: PluginLab](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/ex3/PluginLab.java).
- (1) [Lab: PluginDiscoveryTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/ex3/PluginDiscoveryTest.java). `Ex07.3 · (1) the host finds both plugins through ServiceLoader, each in its own child layer`: two plugins in two distinct layers, each with the host layer as its only parent, holding `plugin.blocklist` and `text.format`, and `plugin.limit` and `text.format`; the host layer holds only `app.host`, `app.api` and `app.model`. `Ex07.3 · (1) plugins are listed and run by module name, whatever the directory order`: both directory orders list `[plugin.blocklist, plugin.limit]`, and order `ORD-13` of 700.00 gives `[Verdict[plugin=blocklist, accepted=false, reason=blocked EUR 700.00], Verdict[plugin=limit, accepted=false, reason=over 500.00 EUR]]`. `Ex07.3 · (1) without uses in app.host, ServiceLoader refuses the lookup`: a host compiled without the `uses` line fails with `` ServiceConfigurationError: dev.interview.javalanguage.m07.ex3.api.Plugin: module app.host does not declare `uses` ``. `Ex07.3 · (1) the same host on the class path cannot load them: its parent layer has no app.api`: the test's own `OrderChecks`, loaded from the class path, is in the unnamed module, whose `getLayer()` is `null`, so the parent becomes the boot layer and resolution fails: a `PluginLoadException` caused by `FindException: Module app.api not found, required by plugin.limit`. Plugin layers must hang below the layer that holds the API.
- (2) [Lab: PluginEncapsulationTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/ex3/PluginEncapsulationTest.java). `Ex07.3 · (2) app.host cannot compile against a plugin's internal package, even when it reads it`: `app.host` with `requires plugin.blocklist;` added still compiles; add a class that names `plugin.blocklist.internal.BlocklistCheck` and the only error is `compiler.err.package.not.visible` ("package plugin.blocklist.internal is declared in module plugin.blocklist, which does not export it"). `Ex07.3 · (2) the host calls the internal provider through Plugin but cannot reflect on its class`: `check` returns `allowed EUR 10.00`; `settings("plugin.blocklist")` throws `InaccessibleObjectException` ("Unable to make field private final java.util.Set plugin.blocklist.internal.BlocklistCheck.blocked accessible: module plugin.blocklist does not "opens plugin.blocklist.internal" to module app.host"); and `instance.getClass().getMethod("name").invoke(instance)` throws `IllegalAccessException` ("… because module plugin.blocklist does not export plugin.blocklist.internal to unnamed module …"). The same public method runs when it is called through the exported interface `Plugin`, and is refused when it is called through the `Method` of its own class, because reflection checks the declaring class's package.
- (3) [Lab: PluginEncapsulationTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/ex3/PluginEncapsulationTest.java). `Ex07.3 · (3) the host reads the opened plugin's private limit with setAccessible`: `settings("plugin.limit")` is `{limitCents=50000}`, `isOpen("plugin.limit", app.host)` is `true`, and the descriptor exports nothing. `Ex07.3 · (3) the same inspector in another module is refused: the opens names app.host only`: the test's own `ConfigInspector`, from the class path, on the same instance throws `InaccessibleObjectException` ("… module plugin.limit does not "opens plugin.limit" to unnamed module …"). The same code, in another module, gets the other answer.
- (4) [Lab: PluginIsolationTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/ex3/PluginIsolationTest.java). `Ex07.3 · (4) each plugin runs against the version of text.format in its own directory`: order `ORD-7` of 120.00 gives `allowed EUR 120.00` (1.0) and `within 500.00 EUR` (2.0). `Ex07.3 · (4) the two text.format modules are distinct modules, classes and loaders; the host has none`: descriptor versions `1.0` and `2.0`, two `Module` objects, two class loaders, two `Formats` classes, and no `text.format` in the host layer.
- (5) [Lab: PluginApiTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/ex3/PluginApiTest.java). `Ex07.3 · (5) the plugins require app.api only and still read app.model`: each plugin's `requires` are exactly `app.api`, `text.format` and the implicit `java.base`, and `canRead(app.model)` is `true`. `Ex07.3 · (5) with a plain requires in app.api, neither plugin compiles against Order`: `plugin.limit` fails with `compiler.err.cant.resolve.location` only ("cannot find symbol … class Order"), because without the transitive edge the module import simply does not bring `Order` and `Verdict` in; `plugin.blocklist`, which imports them by name, fails with `compiler.err.package.not.visible` ("package dev.interview.javalanguage.m07.ex3.model is not visible … declared in module app.model, but module plugin.blocklist does not read it"). One cause gives two different messages, which is worth knowing when a build breaks after someone "tidies" a `module-info.java`.
- (6) [Lab: PluginLoadFailureTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/ex3/PluginLoadFailureTest.java). `Ex07.3 · (6) a split package in a plugin directory is a PluginLoadException caused by LayerInstantiationException`: `plugin.shaded` carries its own copy of the package `text.format` (a shaded helper), and its directory also holds the `text.format` module. Resolution succeeds, because `plugin.shaded` does not read `text.format`, but defining both modules to one class loader fails: "cannot load plugin directory …/plugins/shaded: Package text.format in more than one module", with that `LayerInstantiationException` as the cause. The whole load fails although `plugin.limit`'s directory is fine; loading `plugin.limit` alone works. `Ex07.3 · (6) a plugin directory without its helper is a PluginLoadException caused by FindException`: the cause is `FindException: Module text.format not found, required by plugin.limit`, and `directory()` returns the plugin's directory.

**Alternative approach:** one shared plugin layer: resolve all plugin directories in one configuration (`ModuleFinder.of(dir1, dir2, …)`) and define it with `defineModulesWithManyLoaders`, one class loader per module. **Trade-offs:** plugins can then `requires` each other, and a package split between two plugins that do not read each other no longer fails, because each module has its own loader ([§7](#7-the-module-system-jpms)). But a configuration holds one module per name, and `ModuleFinder.of` with several directories takes the first module of a given name and ignores the later ones [Doc: Java 25 API, ModuleFinder.of](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/module/ModuleFinder.html#of(java.nio.file.Path...)): both plugins would run against `text.format` 1.0, the class-path problem this exercise set out to remove, now without even an error. A system that needs both, plugins that depend on other plugins and private helper versions, builds a tree of layers: shared plugins in one layer, each dependent plugin in a child layer of it. The static `ModuleLayer.defineModulesWithOneLoader(configuration, parents, loader)` takes a list of parent layers for that [Doc: Java 25 API, ModuleLayer.defineModulesWithOneLoader](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ModuleLayer.html#defineModulesWithOneLoader(java.lang.module.Configuration,java.util.List,java.lang.ClassLoader)).

**Interviewer follow-ups.**
- *How did plugin hosts do this on Java 8?* One `URLClassLoader` per plugin with the host's loader as its parent, a `META-INF/services` file in each plugin JAR, and `ServiceLoader.load(Plugin.class, pluginLoader)` [Doc: Java 25 API, ServiceLoader](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/ServiceLoader.html). Private helper versions work that way too, because each loader defines its own copy of a class. What is missing is encapsulation: every public class of every plugin is accessible to the others, and `setAccessible` succeeds on any class-path class, so (2) and (3) can only be agreed, not enforced. Moving such a host to Java 25 does not require modules, since the class-path design still runs ([§10](#10-migration-paths-from-java-8-to-25)). Plugins can move one at a time: a plain JAR in a plugin directory becomes an automatic module, and the entries of its `META-INF/services` files become its `provides` [Doc: Java 25 API, ModuleFinder.of](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/module/ModuleFinder.html#of(java.nio.file.Path...)).
- *Can the host unload a plugin at run time?* Only by forgetting it. There is no method that removes a layer; a class is unloaded only when its defining class loader can be reclaimed by the garbage collector [Doc: JLS 25 §12.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.7). So the host drops its `LoadedPlugin`, and nothing else may keep a plugin object, a plugin `Class`, the layer or the loader reachable: a thread the plugin started, a `ThreadLocal`, a cache keyed by a plugin class or a registered listener each keeps the whole loader alive. That class-loader leak is taken up in [08](08-jvm-memory-and-class-loading.md).
- *One bad plugin directory stops the start-up. Is that right?* For checks that guard money, yes: running without the blocklist is worse than not starting, and failing during resolution, before any order is processed, is the point of reliable configuration ([§7](#7-the-module-system-jpms)). For optional plugins, call `PluginHost.load` once per directory, catch `PluginLoadException` per directory, log it with its cause, and report the failed directories on a health endpoint. `PluginHost` already fails per directory, so only the caller changes.
- *Two plugins need the same 50 MB library in the same version.* With one layer per plugin, each plugin's loader defines its own copy of every class of the library, as the two `Formats` classes of (4) show: two copies to load and keep in memory, and objects that the other plugin sees as instances of a different class, so the plugins cannot pass them to each other. Put shared libraries in a layer between the host and the plugins (the tree of layers above), and keep only the private versions in the plugin directories.

**Tests:** [PluginDiscoveryTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/ex3/PluginDiscoveryTest.java), [PluginEncapsulationTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/ex3/PluginEncapsulationTest.java), [PluginIsolationTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/ex3/PluginIsolationTest.java), [PluginApiTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/ex3/PluginApiTest.java), [PluginLoadFailureTest](../labs/java-language/src/test/java/dev/interview/javalanguage/m07/ex3/PluginLoadFailureTest.java).

</details>

## Check your understanding
**Explain it back.**
1. To a teammate who wants to ship a preview feature because "Java 21 is an LTS, so it is stable": what LTS promises and what it does not, what `--enable-preview` turns on, and why the class files will not start on the next JDK, flag or no flag.
2. To a reviewer who asks for a `default` in every `switch`: when a `switch` must be exhaustive, what a `default` costs in a `switch` over a sealed type or an enum, and what the compiled code does at run time when a library later adds a subtype or a constant.
3. To a colleague who calls pattern matching "just a cast with a name": where a binding is in scope, which patterns match `null` and which never do, what a record pattern calls while it matches, and why the order of guarded labels changes which body runs.
4. To an engineer whose JSON library fails at start-up with `InaccessibleObjectException` after the move to Java 17: what `exports` and `opens` each grant, why the class path no longer helps with JDK internals, and what `--add-opens` fixes and what it costs.
5. To an on-call engineer whose status poller stopped after the move from `HttpURLConnection` to `HttpClient` and logged nothing: what `connectTimeout` covers, which timeout was missing, and what a thread dump would show.
6. To a product owner who asks why a nightly job ran twice in October: what a `LocalDateTime` cannot say, what happens to 02:30 on the two DST change dates in Berlin, and which `java.time` type and which job design avoid it.

**Flashcards.**

<details><summary>A class compiled by JDK 21 with <code>--enable-preview</code>: does it run on JDK 25 with <code>--enable-preview</code>?</summary>

No: its minor version 65535 ties it to the release that compiled it, and JDK 25 refuses it whatever the options ([Q07.03](#q07-03)).

</details>

<details><summary>A <code>switch</code> expression over an enum names every constant. Does it need a <code>default</code>?</summary>

No: it is already exhaustive, and a `default` would hide the compile error you get when a constant is added ([Q07.05](#q07-05)).

</details>

<details><summary>What must every permitted subclass of a sealed type declare?</summary>

How the hierarchy continues: `final`, `sealed` or `non-sealed`; records and enums do it implicitly ([Q07.06](#q07-06)).

</details>

<details><summary>Does <code>if (o instanceof String s || s.isEmpty())</code> compile?</summary>

No: the right side of `||` runs only when the match failed, so `s` is not in scope there ([Q07.09](#q07-09)).

</details>

<details><summary>Does <code>default</code> catch a <code>null</code> selector in a <code>switch</code>?</summary>

No: only `case null` or `case null, default` does; without one the `switch` throws `NullPointerException` ([Q07.11](#q07-11)).

</details>

<details><summary>Code compiled against a sealed type's 2.3 release meets a subtype added in 2.4. What happens in its exhaustive <code>switch</code>?</summary>

The synthetic default that `javac` generated throws `MatchException`; the JVM does not re-check old switches ([Q07.13](#q07-13)).

</details>

<details><summary>A package is exported but not opened. Can a library call <code>setAccessible(true)</code> on a private field in it?</summary>

No: `exports` covers public and protected members only, so it throws `InaccessibleObjectException`; deep reflection needs `opens` ([Q07.17](#q07-17)).

</details>

<details><summary>A request built without <code>timeout(...)</code> goes to a server that accepts the connection and never answers. When does <code>send</code> return?</summary>

Never: `connectTimeout` covers only opening the connection, and the client has no default request timeout ([Q07.20](#q07-20)).

</details>

<details><summary>What does <code>Math.abs(Integer.MIN_VALUE)</code> return, and what does <code>Math.absExact</code> do instead?</summary>

`Integer.MIN_VALUE`, still negative; `absExact` (Java 15) throws `ArithmeticException` ([Q07.21](#q07-21)).

</details>

<details><summary>Which type stores a future appointment that people attend by the local clock?</summary>

A `LocalDateTime` plus the `ZoneId` (or a `ZonedDateTime`), so the zone's rules, not today's offset, decide the instant ([Q07.23](#q07-23)).

</details>

## Connections
- **Builds on:** [01. OOP fundamentals § 1. How Java runs](01-java-oop-fundamentals.md#1-how-java-runs), because the class-file versions behind preview pinning in [§1](#1-the-release-model-cadence-lts-and-preview-features) and the `--release` gate of [§10](#10-migration-paths-from-java-8-to-25) start there; [§ 12. Enums](01-java-oop-fundamentals.md#12-enums), whose `switch` [§2](#2-var-and-switch-expressions) turns into an exhaustive expression and which [§3](#3-sealed-classes-and-interfaces) lets implement a sealed interface; [02. Equality, immutability and records § 6. Records](02-java-equality-immutability-records.md#6-records), because record patterns in [§4](#4-pattern-matching-instanceof-record-patterns-and-unnamed-patterns) match through the record's accessors and records are the usual permitted subtypes of [§3](#3-sealed-classes-and-interfaces); [03. Generics, Q03.05](03-java-generics.md#q03-05), for `var` with the diamond that [§2](#2-var-and-switch-expressions) warns about; [05. Lambdas, streams and `Optional` § 1. Functional interfaces and lambda expressions](05-java-lambdas-streams-optional.md#1-functional-interfaces-and-lambda-expressions), because `var` in lambda parameters and `invokedynamic` reappear in [§2](#2-var-and-switch-expressions) and [§5](#5-pattern-matching-for-switch-guards-dominance-null-and-exhaustiveness); [06. Exceptions, strings and I/O § 2. try, catch and finally](06-java-exceptions-strings-io.md#2-try-catch-and-finally-control-flow-and-compile-time-rules), whose catch-order rule decides how [§8](#8-httpclient-and-the-library-changes-worth-knowing)'s `HttpTimeoutException` and `HttpConnectTimeoutException` handlers may be written, and [§ 10. Internationalization](06-java-exceptions-strings-io.md#10-internationalization-locale-resourcebundle-and-locale-sensitive-formatting), the locale side of the formatting in [§9](#9-date-and-time-from-date-and-calendar-to-javatime).
- **Read next:** [08. JVM memory and class loading](08-jvm-memory-and-class-loading.md), because the module layers and class loaders that [§7](#7-the-module-system-jpms) and [Exercise 07.3](#ex07-3) use are explained there from the JVM's side; [14. Virtual threads](14-concurrency-virtual-threads.md), because they make [§8](#8-httpclient-and-the-library-changes-worth-knowing)'s blocking `send` cheap and are part of the Java 21 step of the LTS map; [20. Spring Boot auto-configuration and configuration](20-spring-boot-autoconfiguration-and-config.md), which owns the application side of [§10](#10-migration-paths-from-java-8-to-25)'s migration (starters, imports, configuration properties) and how Boot packages and starts the application.
- **Uses these ideas later:** [09. Garbage collection](09-jvm-garbage-collection.md) (the collector defaults and tuning flags that move between the LTS steps of [§10](#10-migration-paths-from-java-8-to-25)); [13. Executors and `CompletableFuture`](13-concurrency-executors-and-completablefuture.md) (composing the futures that `sendAsync` returns in [§8](#8-httpclient-and-the-library-changes-worth-knowing)); [16. Spring AOP and proxies](16-spring-aop-and-proxies.md) and [17. Spring transactions](17-spring-transactions.md) (the subclass proxies that the JVM's sealing check in [§3](#3-sealed-classes-and-interfaces) refuses); [18. Spring MVC and REST controllers](18-spring-mvc-and-rest-controllers.md) and [33. REST API design](33-rest-api-design.md) (Spring's `RestClient` on top of a pluggable request factory, one of which is [§8](#8-httpclient-and-the-library-changes-worth-knowing)'s `HttpClient`); [21. Boot Actuator and operations](21-spring-boot-actuator-and-operations.md) (running a scheduled job on one pod only, the other half of [Q07.24](#q07-24)); [22. JDBC](22-jdbc-and-connection-pooling.md), [23. JPA and Hibernate](23-jpa-hibernate-fundamentals.md) and [26. PostgreSQL internals](26-postgresql-internals.md) (how [§9](#9-date-and-time-from-date-and-calendar-to-javatime)'s `java.time` types map to columns, and what `timestamptz` stores); [42. Resilience patterns](42-resilience-patterns.md) (bulkheads that cap concurrent calls per partner, after [§8](#8-httpclient-and-the-library-changes-worth-knowing)'s request timeouts); [43. Distributed transactions and data patterns](43-distributed-transactions-and-data-patterns.md) (the idempotency key that makes [Q07.24](#q07-24)'s second run harmless); [44. Observability](44-observability-logging-metrics-slos.md) (in-flight and completed calls per partner, the signal of a missing timeout); [48. Build with Maven and Gradle](48-build-maven-and-gradle.md) (`maven.compiler.release` and the duplicate-class checks that replace the module path's split-package check of [§7](#7-the-module-system-jpms)); [49. Containers, Kubernetes and AWS](49-containers-kubernetes-and-aws.md) (`jdeps` and `jlink` for a smaller runtime image); [52. DDD and clean architecture](52-ddd-and-clean-architecture.md) (architecture tests that enforce package boundaries without modules and forbid an argument-less `now()`).
- **Comparisons:** [Angular guide, 06. TypeScript type system essentials § 4. Unions, intersections and discriminated unions](../../angular-fullstack-guide/modules/06-ts-type-system-essentials.md#4-unions-intersections-and-discriminated-unions), where a discriminated union checked with `never` plays the role of [§3](#3-sealed-classes-and-interfaces)'s sealed type and [§5](#5-pattern-matching-for-switch-guards-dominance-null-and-exhaustiveness)'s exhaustive `switch`, and where a plain `default` hides a missing case just as it does in Java; the difference is that TypeScript's check is erased, while `javac` adds a `MatchException` default as a run-time backstop; [Angular guide, 05. Modules, memory and modern features § 1. ES modules](../../angular-fullstack-guide/modules/05-js-modules-memory-modern-features.md#1-es-modules-static-structure-linking-and-live-bindings), where the engine links every import before any code runs, as module resolution in [§7](#7-the-module-system-jpms) checks the `requires` graph at start-up; [Angular guide, 39. Version history and migrations § 3. How Angular ships](../../angular-fullstack-guide/modules/39-version-history-and-migrations.md#3-how-angular-ships-semantic-versioning-the-release-cadence-support-windows-and-the-deprecation-policy) and [§ 8. Skipping versions safely](../../angular-fullstack-guide/modules/39-version-history-and-migrations.md#8-skipping-versions-safely-one-major-per-hop-node-and-typescript-ranges-and-libraries-that-block-a-hop), a framework's release cadence, support windows and one-major-per-hop upgrades, against [§1](#1-the-release-model-cadence-lts-and-preview-features)'s vendor-chosen LTS releases and [§10](#10-migration-paths-from-java-8-to-25)'s cumulative removals, which let a Java service jump LTS steps at the cost of harder diagnosis.
