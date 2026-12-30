# VERSIONS

The versions this guide is written against. Checked on 2026-10-25 by session S20261025-0027-claudecode.

Rule: a later session that finds a newer version adds a new dated row. It never silently changes a version used by existing content.

Method: Maven artifacts were read from `https://repo1.maven.org/maven2/<group>/<artifact>/maven-metadata.xml` (newest non-milestone/RC/SNAPSHOT). The "Released" column for Maven artifacts is the Maven Central upload date (HTTP `Last-Modified` of the POM), which can be a day or so after the upstream announcement. Boot-managed versions were read from `https://repo1.maven.org/maven2/org/springframework/boot/spring-boot-dependencies/4.1.2/spring-boot-dependencies-4.1.2.pom`. Everything marked "(eol.date)" comes from endoflife.date as a cross-check because the vendor page was not retrievable (see Open items).

Chosen Spring Boot line for labs: **4.1.2** (current GA, 2026-10-22). Spring Boot 4.2.0-RC1 exists on Maven Central (2026-10-22) but is a release candidate and is not used.

## Status vocabulary

### Java (JEP statuses)
- Preview feature: fully specified and implemented but impermanent; off by default, needs `--enable-preview`; may become final or be removed. Source: https://openjdk.org/jeps/12
- Incubator module/API: lives in `jdk.incubator.*`, not part of Java SE. Source: https://openjdk.org/jeps/12
- Experimental: early low-level HotSpot features unlocked explicitly at run time (`-XX:+UnlockExperimentalVMOptions`); also used for JFR "Experimental" features. Source: https://openjdk.org/jeps/12
- Deprecated: `@Deprecated`; deprecated for removal: `@Deprecated(forRemoval=true)` ("terminally deprecated", emits removal warnings); removed: gone from the release (e.g. JEP 504 Remove the Applet API, JDK 26). Sources: https://openjdk.org/jeps/12 , https://openjdk.org/projects/jdk/26/
- JEP page Status field: "Closed / Delivered" plus a Release field = final in that release (e.g. https://openjdk.org/jeps/444).

### Spring
- GA = general availability (e.g. 4.1.2); M# = milestone; RC# = release candidate; SNAPSHOT = nightly. Only GA is used by the guide. Deprecated APIs are kept and marked where feasible; minor/major releases may break APIs. Source: https://github.com/spring-projects/spring-boot/wiki/Supported-Versions
- Support: OSS vs commercial windows per minor. Source: https://spring.io/projects/spring-boot#support

### OpenTelemetry
- Signal lifecycle: Development (formerly Experimental), Stable, Deprecated, Removed. "alpha/beta/rc/development" are only version-suffix naming conventions, not lifecycle levels. Source: https://opentelemetry.io/docs/specs/otel/versioning-and-stability/
- Semantic convention document status badges: Stable, Release Candidate, Development, Mixed. Source: https://github.com/open-telemetry/semantic-conventions (docs/*/README.md at v1.44.0)

### Jenkins
- LTS (Long-Term Support) line: baseline chosen every 12 weeks, three point releases X.1-X.3, only important bug/security backports. Weekly: every change, numbered 2.N. Source: https://www.jenkins.io/download/lts/
- Plugin deprecation/adoption flags are shown on https://plugins.jenkins.io/ (none reported by the plugin API for the four plugins below, `deprecations` field empty).

## Version table

Latest = newest GA found on 2026-10-25. "Managed by Boot 4.1.2" = value in `spring-boot-dependencies` 4.1.2 (blank = not managed / not a Boot dependency key).

| Component | Version (latest stable) | Managed by Boot 4.1.2 | Released | Support / EOL policy | Source |
|---|---|---|---|---|---|
| Java LTS (Oracle JDK 25 / Temurin 25) | 25 (25.0.5 Oracle / 25.0.5+8 Temurin) | n/a (Boot 4.1 supports Java 17-26 per eol.date) | GA 2025-09-16; 25.0.5 2026-10-21 | Oracle 25: premier Sept 2030, extended Sept 2033 (Oracle roadmap, checked 2026-10-25); Temurin 25: available at least to Sep 2031 (adoptium.net/support, checked 2026-10-25) | https://openjdk.org/projects/jdk/ ; https://www.oracle.com/java/technologies/java-se-support-roadmap.html ; https://adoptium.net/support/ ; https://endoflife.date/api/eclipse-temurin.json |
| Java latest feature release | 27 (27.0.1) | not in Boot 4.1 supported range 17-26 | GA 2026-09-15 | Non-LTS; Oracle premier support to March 2027, no extended support (Oracle roadmap, checked 2026-10-25); Temurin 27 to Mar 2027 (adoptium.net/support) | https://openjdk.org/projects/jdk/27/ |
| Previous LTS still in use | 21 (GA 2023-09-19), 17 (GA 2021-09-14) | | | see Support policies | https://openjdk.org/projects/jdk/ |
| Spring Boot | 4.1.2 | n/a | 2026-10-22 (4.1.0 GA 2026-06-30 per api.spring.io generations) | OSS to 2027-07-31, commercial to 2028-07-31 (api.spring.io generations, checked 2026-10-25) | https://api.spring.io/projects/spring-boot/generations ; https://spring.io/projects/spring-boot#support ; https://endoflife.date/api/spring-boot.json ; https://repo1.maven.org/maven2/org/springframework/boot/spring-boot/maven-metadata.xml |
| Spring Boot previous GA line | 4.0.9 (OSS to 2026-12-31, commercial 2027-12-31); 3.5.16 (OSS ended 2026-06-30, commercial to 2032-06-30); both from api.spring.io generations, checked 2026-10-25 | | 4.0.9 2026-10-22 | | https://endoflife.date/api/spring-boot.json |
| Spring Framework | 7.0.10 | 7.0.10 | 2026-10-22 | 7.0 line: OSS to 2027-07-31, commercial 2028-07-31 (api.spring.io generations, checked 2026-10-25). 7.1.0-RC1 exists, not GA | https://api.spring.io/projects/spring-framework/generations ; https://repo1.maven.org/maven2/org/springframework/spring-core/maven-metadata.xml |
| Spring Security | 7.1.2 | 7.1.2 | 2026-10-22 | 7.1: OSS to 2027-07-31, commercial 2028-07-31 (api.spring.io generations, checked 2026-10-25). 7.2.0-RC1 exists, not GA | https://api.spring.io/projects/spring-security/generations ; https://repo1.maven.org/maven2/org/springframework/security/spring-security-core/maven-metadata.xml |
| Spring Data release train | 2026.0.2 (`spring-data-bom`) | 2026.0.2 | 2026-10-22 | follows Boot/Framework window; 2026.1.0-RC1 exists, not GA | https://repo1.maven.org/maven2/org/springframework/data/spring-data-bom/maven-metadata.xml |
| Spring Data JPA | 4.1.2 | via train 2026.0.2 | 2026-10-22 | as above | https://repo1.maven.org/maven2/org/springframework/data/spring-data-jpa/maven-metadata.xml |
| Spring for Apache Kafka | 4.1.2 | 4.1.2 | 2026-10-22 | as above | https://repo1.maven.org/maven2/org/springframework/kafka/spring-kafka/maven-metadata.xml |
| Spring for GraphQL | 2.0.6 | 2.0.6 | 2026-10-22 | as above; 2.1.0-RC1 exists, not GA | https://repo1.maven.org/maven2/org/springframework/graphql/spring-graphql/maven-metadata.xml |
| grpc-java | 1.85.1 | not managed | 2026-10-20 | No LTS; the current release and the one before it get bug and security fixes; releases about every 6 weeks (grpc.io FAQ, checked 2026-10-29) | https://grpc.io/docs/what-is-grpc/faq/#how-long-are-grpc-releases-supported-for ; https://repo1.maven.org/maven2/io/grpc/grpc-core/maven-metadata.xml |
| Spring gRPC (`org.springframework.grpc`) | 1.1.2 | 1.1.2 (`spring-grpc.version`) | 2026-10-22 | 1.1.x (initial release 2026-06-30, paired with Boot 4.1.x): OSS to 2027-07-31, commercial to 2028-07-31; 1.0.x (Boot 4.0.x) OSS to 2026-12-31 (api.spring.io generations, checked 2026-10-29; its latestPatch field still showed 1.1.1) | https://api.spring.io/projects/spring-grpc/generations ; https://repo1.maven.org/maven2/org/springframework/grpc/spring-grpc-core/maven-metadata.xml |
| Hibernate ORM (`hibernate-core`) | 7.4.14.Final | 7.4.13.Final | 2026-10-25 (Central upload) | 7.4 is the latest stable series, the only one the team commits to maintain; 7.2 and 6.6 are limited-support (restricted backports, releases not guaranteed); 7.3 and older are end-of-life; 8.0 is in development (8.0.0.Beta4, 2026-10-28). No community LTS (hibernate.org releases and maintenance-policy pages, checked 2026-10-29). Boot-managed 7.4.13.Final is in the latest stable series | https://hibernate.org/orm/releases/ ; https://hibernate.org/support/maintenance-policy/ ; https://repo1.maven.org/maven2/org/hibernate/orm/hibernate-core/maven-metadata.xml |
| PostgreSQL server | 18 (18.6) | n/a | 18.0 2025-09-25; 18.6 2026-08-11 | 5 years from first release; 18 EOL 2030-11-14; 17 EOL 2029-11-08; 14 EOL 2026-11-12 | https://www.postgresql.org/support/versioning/ |
| PostgreSQL JDBC (`org.postgresql:postgresql`) | 42.7.14 | 42.7.14 | 2026-10-07 | Latest 42.x: security fixes, features, bug fixes; 42.2.x (last line for Java 6 and 7): security and critical bug fixes only; all other versions: security fixes on request (SECURITY.md, checked 2026-10-29) | https://github.com/pgjdbc/pgjdbc/blob/master/SECURITY.md ; https://repo1.maven.org/maven2/org/postgresql/postgresql/maven-metadata.xml |
| HikariCP (`com.zaxxer:HikariCP`, Boot's default pool) | 7.1.0 | 7.0.2 | 7.0.2 2025-08-19 (Central upload); 7.1.0 2026-06-14 (Central metadata) | No published support or EOL policy (no SECURITY.md; README checked 2026-11-01); guide content uses the Boot-managed 7.0.2 | https://repo1.maven.org/maven2/com/zaxxer/HikariCP/maven-metadata.xml ; spring-boot-dependencies 4.1.2 pom (`hikaricp.version` 7.0.2) |
| Redis open source | 8.10.2 (GitHub latest release; no 9.x tag in github.com/redis/redis as of 2026-10-25; endoflife.date also lists 8.10 as the newest cycle) | n/a | 8.10.2 2026-09-17 (security release); 8.10.0 2026-07-29 | Support dates not read from a vendor page. Licence: 8.0 and later tri-licensed RSALv2 / SSPLv1 / AGPLv3 at the user's option (LICENSE.txt at tag 8.10.2); 7.4-7.8 RSALv2 or SSPLv1; 7.2 and earlier BSD-3 (README at 8.10.2) | https://github.com/redis/redis/releases ; https://raw.githubusercontent.com/redis/redis/8.10.2/LICENSE.txt ; https://redis.io/blog/agplv3/ |
| Lettuce (`lettuce-core`) | 7.9.0.RELEASE (8.0.0.BETA1 exists, not stable) | 7.5.2.RELEASE | 2026-10-14 | Official Redis client policy: the latest major.minor is the maintained line; non-critical fixes are not backported; critical bugs and CVEs are backported to the latest patch of a major.minor and may reach older lines (redis.io client support policy, checked 2026-10-29) | https://redis.io/docs/latest/develop/clients/version-support/ ; https://repo1.maven.org/maven2/io/lettuce/lettuce-core/maven-metadata.xml |
| MongoDB server | 9.0 (9.0.4) | n/a | 9.0.4 2026-10-14 | 9.0 EOL 2031-10-31 (eol.date). Previous: 8.3, 8.0, 7.0 | https://www.mongodb.com/docs/manual/release-notes/ ; https://endoflife.date/api/mongodb.json |
| MongoDB Java driver (`mongodb-driver-sync`) | 5.13.0 | 5.8.1 (`mongodb.version`) | 2026-09-25 | UNVERIFIED: MongoDB publishes no driver EOL schedule; its lifecycle page only says drivers released more than 3 years after a server version's EOL are not compatible with that server (checked 2026-10-29) | https://www.mongodb.com/legal/support-policy/lifecycles ; https://repo1.maven.org/maven2/org/mongodb/mongodb-driver-sync/maven-metadata.xml |
| Apache Cassandra | 5.0.9 (6.0-alpha2 exists, not stable) | n/a | 5.0.9 2026-08-07 | 5.0 (latest GA) maintained until the 8.0 release; 4.1 until 7.0; 4.0 until 6.0; older versions unmaintained, CVE fixes case by case (cassandra.apache.org download page, checked 2026-10-29) | https://cassandra.apache.org/_/download.html ; https://repo1.maven.org/maven2/org/apache/cassandra/cassandra-all/maven-metadata.xml ; https://endoflife.date/api/apache-cassandra.json |
| Cassandra Java driver (`java-driver-core`) | 4.19.4 | 4.19.4 (`cassandra-driver.version`) | 2026-09-25 | UNVERIFIED: no version support policy published (SECURITY.md covers reporting and the security model only, checked 2026-10-29); treat only the latest release as maintained | https://repo1.maven.org/maven2/org/apache/cassandra/java-driver-core/maven-metadata.xml |
| Apache Kafka (broker + `kafka-clients`) | 4.4.0 | 4.2.2 (`kafka.version`) | 2026-10-06 | Supported releases (bugfix releases only for these): 4.4.0 (released 2026-10-22), 4.3.2, 4.2.2; policy is bugfix releases for the last 3 minor releases, about 3 a year (kafka.apache.org downloads page and the Time Based Release Plan wiki, checked 2026-10-29). Boot-managed 4.2.2 is the oldest supported line | https://kafka.apache.org/community/downloads/ ; https://cwiki.apache.org/confluence/display/KAFKA/Time+Based+Release+Plan ; https://repo1.maven.org/maven2/org/apache/kafka/kafka-clients/maven-metadata.xml |
| Kafka Streams (`kafka-streams`) | 4.4.0 | 4.2.2 (same `kafka.version`) | 2026-10-06 | same as Apache Kafka (released together) | https://repo1.maven.org/maven2/org/apache/kafka/kafka-streams/maven-metadata.xml |
| RabbitMQ (comparison only) | 4.4.0 | n/a | 2026-10-19 (GitHub release) | 4.3 shown with extended support to 2030-06-30; 4.2 EOL 2026-07-31 (eol.date) | https://github.com/rabbitmq/rabbitmq-server/releases ; https://endoflife.date/api/rabbitmq.json |
| Resilience4j | 2.4.0 | not managed | 2026-03-14 | UNVERIFIED: the project publishes no support or EOL policy (README.adoc and repository checked 2026-10-29, no SECURITY.md); treat only the latest release as maintained | https://github.com/resilience4j/resilience4j ; https://repo1.maven.org/maven2/io/github/resilience4j/resilience4j-core/maven-metadata.xml |
| Micrometer | 1.17.2 | 1.17.2 | 2026-10-22 | 1.17.x (initial release 2026-06): OSS to 2027-07, enterprise to 2028-07; 1.16.x OSS to 2026-12; 1.18.x planned 2026-11 (1.18.0-RC1 exists, not GA). micrometer.io/support, checked 2026-10-29 | https://micrometer.io/support/ ; https://repo1.maven.org/maven2/io/micrometer/micrometer-core/maven-metadata.xml |
| Micrometer Tracing | 1.7.2 | 1.7.2 | 2026-10-22 | 1.7.x (initial release 2026-06): OSS to 2027-07, enterprise to 2028-07; 1.6.x OSS to 2026-12; 1.8.x planned 2026-11 (1.8.0-RC1 exists, not GA). micrometer.io/support, checked 2026-10-29 | https://micrometer.io/support/ ; https://repo1.maven.org/maven2/io/micrometer/micrometer-tracing/maven-metadata.xml |
| OpenTelemetry Java API/SDK (`opentelemetry-api`) | 1.67.0 | 1.62.0 (`opentelemetry.version`) | 2026-10-09 | Stable APIs per signal, see feature notes | https://github.com/open-telemetry/opentelemetry-java/releases ; https://repo1.maven.org/maven2/io/opentelemetry/opentelemetry-api/maven-metadata.xml |
| OpenTelemetry Java agent (`opentelemetry-javaagent`) | 2.33.0 | not managed | 2026-10-23 | | https://github.com/open-telemetry/opentelemetry-java-instrumentation/releases |
| OTel Spring Boot starter (`opentelemetry-spring-boot-starter`) | 2.33.0 | not managed | 2026-10-23 | | https://repo1.maven.org/maven2/io/opentelemetry/instrumentation/opentelemetry-spring-boot-starter/maven-metadata.xml |
| OpenTelemetry Collector (core) | v0.163.0 | n/a | 2026-10-14 | pre-1.0 (0.x) distribution | https://github.com/open-telemetry/opentelemetry-collector/releases |
| OpenTelemetry Collector contrib | v0.163.0 | n/a | 2026-10-14 | pre-1.0 (0.x) | https://github.com/open-telemetry/opentelemetry-collector-contrib/releases |
| OTel semantic conventions | 1.44.0 | n/a | 2026-08-04 | see feature notes | https://github.com/open-telemetry/semantic-conventions/releases |
| OTel specification | 1.62.0 | n/a | 2026-10-22 | | https://github.com/open-telemetry/opentelemetry-specification/releases |
| JUnit (Jupiter/Platform) | 6.1.3 | 6.0.3 (`junit-jupiter.version`) | 2026-08-07 | Supported: 6.1.x and 5.14.x; older than 5.14 unsupported. 6.0.x (the Boot-managed line) is not listed as supported (SECURITY.md "Supported Versions", checked 2026-10-29) | https://github.com/junit-team/junit-framework/blob/main/SECURITY.md ; https://repo1.maven.org/maven2/org/junit/jupiter/junit-jupiter/maven-metadata.xml |
| Mockito (`mockito-core`) | 5.24.0 | 5.23.0 | 2026-09-23 | Only the current major (5.x) is supported; changes are not backported to older majors (README, checked 2026-10-29) | https://github.com/mockito/mockito#current-version-is-5x ; https://repo1.maven.org/maven2/org/mockito/mockito-core/maven-metadata.xml |
| Testcontainers (`testcontainers`, 2.x modules e.g. `testcontainers-junit-jupiter`) | 2.0.5 | 2.0.5 | 2026-04-20 | UNVERIFIED: the project publishes no support or EOL policy (no SECURITY.md, nothing in README; checked 2026-10-29); treat only the latest release as maintained. Note: 1.21.4 is the last 1.x (`org.testcontainers:junit-jupiter`) | https://repo1.maven.org/maven2/org/testcontainers/testcontainers/maven-metadata.xml |
| Apache Maven | 3.10.0 (current; 3.9.16 previous stable) | n/a | 2026-10-01 | Maven 4: 4.0.0-rc-7 release candidate, "NOT safe for production" | https://maven.apache.org/download.cgi |
| MapStruct | 1.6.3 (1.7.0.Beta2 exists, not stable) | not managed | 1.6.3 2024-11-09 (Central upload) | Security fixes for the latest minor line only; older minor lines get no backports (SECURITY.md, checked 2026-10-29) | https://github.com/mapstruct/mapstruct/blob/main/SECURITY.md ; https://repo1.maven.org/maven2/org/mapstruct/mapstruct/maven-metadata.xml |
| spotless-maven-plugin | 3.10.4 | not managed | 2026-10-08 | | https://repo1.maven.org/maven2/com/diffplug/spotless/spotless-maven-plugin/maven-metadata.xml |
| google-java-format | 1.37.0 | n/a | 2026-10-01 | | https://repo1.maven.org/maven2/com/google/googlejavaformat/google-java-format/maven-metadata.xml |
| palantir-java-format | 2.102.0 | n/a | 2026-10-05 | | https://repo1.maven.org/maven2/com/palantir/javaformat/palantir-java-format/maven-metadata.xml |
| Jenkins LTS | 2.580.1 | n/a | 2026-09-30 (build date in update center) | New LTS baseline every 12 weeks, 3 point releases (X.1-X.3) each 4 weeks; weekly line currently 2.587 (2026-10-20) | https://updates.jenkins.io/stable/latestCore.txt (redirects to dynamic-stable-2.580.1) ; https://www.jenkins.io/download/lts/ |
| Jenkins plugin: Pipeline (`workflow-aggregator`) | 608.v67378e9d3db_1 | n/a | 2025-03-19 | requires core 2.479.3 | https://plugins.jenkins.io/workflow-aggregator/ |
| Jenkins plugin: Kubernetes | 4560.vc25b_83890c34 | n/a | 2026-10-08 | requires core 2.516.3 | https://plugins.jenkins.io/kubernetes/ |
| Jenkins plugin: Credentials Binding | 728.v902a_273b_8947 | n/a | 2026-07-09 | requires core 2.479.3 | https://plugins.jenkins.io/credentials-binding/ |
| Jenkins plugin: Configuration as Code | 2136.veb_3a_554550b_f | n/a | 2026-10-13 | requires core 2.541.1 | https://plugins.jenkins.io/configuration-as-code/ |
| Gradle (comparison) | 9.8.2 | n/a | 2026-10-19 | Each new minor ends the previous minors of the same major; the previous major is maintenance only (critical and security fixes on its last minor); the major before that is EOL (Gradle user guide, Release end-of-life Policy, checked 2026-10-29) | https://docs.gradle.org/current/userguide/feature_lifecycle.html ; https://github.com/gradle/gradle/releases ; https://endoflife.date/api/gradle.json |
| Docker Engine (comparison) | 29.9.2 | n/a | 2026-10-20 | 28 EOL 2026-05-13 (eol.date) | https://github.com/moby/moby/releases ; https://endoflife.date/api/docker-engine.json |
| jcstress (`jcstress-core`) | 0.16 | n/a | 2023-02-27 (Central upload) | Only 0.16 on Central; no newer release published | https://repo1.maven.org/maven2/org/openjdk/jcstress/jcstress-core/maven-metadata.xml |
| JMH (`jmh-core`, `jmh-generator-annprocess`) | 1.37 | not managed | 2023-08-03 (Central `lastUpdated`) | No published support or EOL policy; 1.37 is the latest release on Central (maven-metadata, checked 2026-12-10). Used in `labs/jvm` at test scope only (module 10) | https://repo1.maven.org/maven2/org/openjdk/jmh/jmh-core/maven-metadata.xml |
| Flyway (`flyway-core`) | 13.11.1 | 12.4.0 (`flyway.version`) | 2026-10-21 | UNVERIFIED: Redgate publishes no support or EOL policy for Flyway engine versions (no SECURITY.md in github.com/flyway/flyway; its documented policy covers which database versions are supported, not Flyway's own releases; checked 2026-10-29); treat only the latest release as maintained | https://repo1.maven.org/maven2/org/flywaydb/flyway-core/maven-metadata.xml |
| Liquibase (`liquibase-core`) | 5.0.4 | 5.0.4 | 2026-08-20 | UNVERIFIED: no version support or EOL policy for the open-source edition (SECURITY.md is a disclosure policy only; the support article at support.liquibase.com returned HTTP 403; checked 2026-10-29); treat only the latest release as maintained. Licence: `LICENSE.txt` is Apache License 2.0 at tag v4.33.0 and FSL-1.1-ALv2 (Functional Source License, Apache 2.0 future licence) at tag v5.0.4 | https://github.com/liquibase/liquibase/blob/v5.0.4/LICENSE.txt ; https://repo1.maven.org/maven2/org/liquibase/liquibase-core/maven-metadata.xml |

## Support policies

- Java: a feature release every 6 months (March, September); an LTS every 2 years, currently 17, 21, 25; Oracle names Java 29 (September 2027) as "the next planned LTS release", a date its roadmap marks "subject to change" (read 2026-11-29; other vendors publish their own LTS lists). Non-LTS releases get about 6 months of updates (JDK 27 Oracle premier support to March 2027). Oracle premier / extended support: 17 Sept 2026 / Sept 2029; 21 Sept 2028 / Sept 2031; 25 Sept 2030 / Sept 2033. Temurin end of availability: 17 at least Oct 2027; 21 at least Dec 2029; 25 at least Sep 2031. Sources (checked 2026-10-25): https://openjdk.org/projects/jdk/ ; https://www.oracle.com/java/technologies/java-se-support-roadmap.html ; https://adoptium.net/support/ .
- Spring Boot: new minor roughly every 6 months (May and November target); minor versions get at least 12 months OSS support; majors at least 3 years; commercial support extends further. Managed third-party libraries get only patch upgrades within a Boot patch release. Source: https://github.com/spring-projects/spring-boot/wiki/Supported-Versions . Concrete per-version dates (https://api.spring.io/projects/spring-boot/generations, checked 2026-10-25): 4.1 OSS 2027-07-31 / commercial 2028-07-31; 4.0 OSS 2026-12-31 / commercial 2027-12-31; 3.5 OSS ended 2026-06-30 / commercial 2032-06-30.
- PostgreSQL: new major yearly; each major supported 5 years from first release; minor releases at least quarterly. Source: https://www.postgresql.org/support/versioning/
- Jenkins: weekly releases plus an LTS baseline every 12 weeks, with X.1, X.2, X.3 point releases; LTS gets only backported important fixes. Source: https://www.jenkins.io/download/lts/
- Micrometer and Micrometer Tracing: per the vendor table, a new minor about every 6 months, each with about 13 months of OSS support (free security updates and bugfixes, per the VMware Tanzu OSS support policy) and enterprise support beyond; older lines not listed are end of life. Month-level dates per branch are in the version table. Source (checked 2026-10-29): https://micrometer.io/support/ .
- Hibernate ORM: only the latest stable series (7.4 on 2026-10-29) and the development series (8.0) are fully maintained and actively released; limited-support series (7.2, 6.6) get highly restricted backports and occasional releases that should not be expected; end-of-life series get nothing. There is no long-term community support; longer support is commercial. Sources (checked 2026-10-29): https://hibernate.org/orm/releases/ ; https://hibernate.org/support/maintenance-policy/ .
- Apache Kafka: goal of 3 releases a year (one every 4 months); bugfix releases are made only for supported releases, which the project defines as the last 3 releases; rolling upgrade is tested from each release of the past year to the latest. Supported on 2026-10-29: 4.4.0, 4.3.2, 4.2.2. Sources (checked 2026-10-29): https://kafka.apache.org/community/downloads/ ; https://cwiki.apache.org/confluence/display/KAFKA/Time+Based+Release+Plan ("What Is Our EOL Policy?").
- JUnit: the security policy lists the supported lines, on 2026-10-29 6.1.x and 5.14.x; anything older than 5.14 is unsupported, and 6.0.x is not listed, so a project on the Boot-managed 6.0.x line should move to 6.1.x for fixes. Source (checked 2026-10-29): https://github.com/junit-team/junit-framework/blob/main/SECURITY.md .
- Mockito: one major version is supported at a time (5.x on 2026-10-29) and changes are not backported to older majors; a new minor or patch reaches Maven Central roughly monthly. Source (checked 2026-10-29): https://github.com/mockito/mockito/blob/main/README.md .
- Liquibase licence: releases up to 4.x are Apache License 2.0 (`LICENSE.txt` at tag v4.33.0); the current 5.x line is FSL-1.1-ALv2, a source-available licence that converts to Apache 2.0 later (`LICENSE.txt` at tag v5.0.4). Both read 2026-10-29. Check this before adopting 5.x where only OSI licences are allowed.
- gRPC (grpc-java): no LTS releases; the current release and the previous one get bug and security fixes; releases about every 6 weeks. Source (checked 2026-10-29): https://grpc.io/docs/what-is-grpc/faq/ .
- PostgreSQL JDBC (pgjdbc): the latest 42.x gets everything; 42.2.x gets security and critical bug fixes; older versions get security fixes on request. Source (checked 2026-10-29): https://github.com/pgjdbc/pgjdbc/blob/master/SECURITY.md .
- Lettuce (an official Redis client): the latest major.minor is the maintained line; only critical bugs and CVEs are backported. Source (checked 2026-10-29): https://redis.io/docs/latest/develop/clients/version-support/ .
- Apache Cassandra: three stable lines maintained, each until a named later major ships (5.0 until 8.0, 4.1 until 7.0, 4.0 until 6.0); CVE fixes for older lines case by case. Source (checked 2026-10-29): https://cassandra.apache.org/_/download.html .
- MapStruct: security fixes for the latest minor line only. Source (checked 2026-10-29): https://github.com/mapstruct/mapstruct/blob/main/SECURITY.md .
- Gradle: a release about every 6 weeks; a new minor ends the previous minors of that major; a new major puts the previous major into maintenance (critical and security fixes on its last minor) and ends the one before it. Source (checked 2026-10-29): https://docs.gradle.org/current/userguide/feature_lifecycle.html .
- MongoDB / Redis / RabbitMQ / Docker dates are from endoflife.date only (cross-check source, not vendor).

## Feature status notes

### Java concurrency JEPs (from openjdk.org JEP and release pages)

| Feature | JEP | JDK 21 | JDK 25 (latest LTS) | JDK 26 | JDK 27 (latest release) |
|---|---|---|---|---|---|
| Variable handles (`VarHandle` access modes and fences) | 193 (Closed/Delivered, release 9; openjdk.org/jeps/193, checked 2026-12-18) | final | final | not re-read | not re-read |
| Spin-wait hint `Thread.onSpinWait()` | 285 (Closed/Delivered, release 9; openjdk.org/jeps/285, checked 2026-12-17) | final | final | not re-read | not re-read |
| Reimplemented legacy socket API (`Socket`, `ServerSocket` on `NioSocketImpl`) | 353 (Closed/Delivered, release 13; openjdk.org/jeps/353, checked 2026-12-17) | final | final | not re-read | not re-read |
| Virtual threads | 444 (Closed/Delivered, release 21) | final | final | final | final |
| Virtual threads without pinning on `synchronized` | 491 (Closed/Delivered, release 24) | n/a (pins) | fixed | fixed | fixed |
| Biased locking disabled by default and deprecated (HotSpot) | 374 (Closed/Delivered, release 15; openjdk.org/jeps/374, checked 2026-12-18); `UseBiasedLocking` obsolete in 18 and expired in 19 (HotSpot `arguments.cpp` flag table, jdk-18-ga) | removed (flag unrecognized) | removed (flag unrecognized) | not re-read | not re-read |
| Concurrency updates (adders and accumulators, `ConcurrentHashMap` cache methods, `ForkJoinPool` improvements, "additional Lock and Future classes": `StampedLock` is `@since 1.8`, the JEP names no lock class) | 155 (Closed/Delivered, release 8; openjdk.org/jeps/155, checked 2026-12-23) | final | final | not re-read | not re-read |
| More concurrency updates (`Flow` publish-subscribe interfaces, `CompletableFuture` timeouts (`orTimeout`, `completeOnTimeout`), `delayedExecutor` and subclass support; `copy`, `minimalCompletionStage`, `failedFuture` are `@since 9` in the JDK 25 source) | 266 (Closed/Delivered, release 9; openjdk.org/jeps/266, checked 2026-12-30) | final | final | not re-read | not re-read |
| Field padding against false sharing (`@Contended`, HotSpot; annotation `jdk.internal.vm.annotation.Contended`, not exported; application classes need `-XX:-RestrictContended`) | 142 (Closed/Delivered, release 8; openjdk.org/jeps/142, checked 2026-12-24); flags `EnableContended`, `RestrictContended`, `ContendedPaddingWidth` (HotSpot `globals.hpp`, jdk-25-ga) | final | final | not re-read | not re-read |
| Structured concurrency | 453 (JDK 21 preview) ... 505 (5th preview, JDK 25) -> 525 (6th preview, JDK 26) -> 533 (7th preview, JDK 27, Closed/Delivered) | preview (JEP 453, Closed/Delivered in 21; openjdk.org/jeps/453, checked 2026-10-25) | preview (5th, JEP 505) | preview (6th, JEP 525) | preview (7th, JEP 533), needs `--enable-preview` |
| Scoped values | 506 (Closed/Delivered, release 25) | preview (JEP 446, Closed/Delivered in 21; openjdk.org/jeps/446, checked 2026-10-25) | final | final | final (no new JEP in 27) |
| Stable values / Lazy constants | 502 Stable Values (preview, JDK 25) -> 526 Lazy Constants (2nd preview, JDK 26) -> 531 (3rd preview, JDK 27) | n/a | preview | preview | preview |
| Vector API | 508 (10th incubator, JDK 25) -> 529 (11th, 26) -> 537 (12th, 27) | | incubator | incubator | incubator |
| Primitive types in patterns | 507 (3rd preview, 25) -> 530 (4th, 26) -> 532 (5th, 27) | | preview | preview | preview |

Sources: https://openjdk.org/jeps/444 , https://openjdk.org/jeps/491 , https://openjdk.org/jeps/506 , https://openjdk.org/jeps/533 , https://openjdk.org/projects/jdk/25/ , https://openjdk.org/projects/jdk/26/ , https://openjdk.org/projects/jdk/27/ . JEP 533 (JDK 27) changes: `Joiner` gains an exception type parameter, `open(UnaryOperator)` added, `awaitAll()` removed, `onTimeout()` replaced by `timeout()`. Cells marked "not re-read" for JDK 21 were not fetched from the JEP page this session.

### Java library JEPs (from openjdk.org JEP pages, checked 2026-11-22)

| Feature | JEP | JDK 21 | JDK 22 | JDK 23 | JDK 24 | JDK 25 (latest LTS) |
|---|---|---|---|---|---|---|
| Stream gatherers (`Stream.gather`, `Gatherer`, `Gatherers`) | 461 (Preview, Closed/Delivered, release 22) -> 473 (Second Preview, Closed/Delivered, release 23, "without change") -> 485 (Closed/Delivered, release 24, finalized "without change") | n/a | preview | preview | final | final (`@since 24` in JDK 25.0.5.1 `src.zip`) |

Sources: https://openjdk.org/jeps/461 , https://openjdk.org/jeps/473 , https://openjdk.org/jeps/485 .

### Java language JEPs (from openjdk.org JEP pages, checked 2026-11-28)

Each JEP's Status and Release fields were read from its page on 2026-11-28 (SEC-M07-01). "Closed / Delivered" with a Release = delivered in that release.

| Feature | JEPs: preview or incubator rounds (release) | Final JEP (release) | Status in JDK 25 (latest LTS) |
|---|---|---|---|
| Date and time API (`java.time`) | none | 150 (8) | final |
| Module system | none | 261 (9) | final |
| `var` for local variables | none | 286 (10) | final |
| `var` in lambda parameters | none | 323 (11) | final |
| HTTP Client (`java.net.http`) | 110 incubator (9) | 321 (11) | final |
| Switch expressions | 325 (12), 354 (13) | 361 (14) | final |
| Text blocks | 355 (13), 368 (14) | 378 (15) | final |
| Pattern matching for `instanceof` | 305 (14), 375 (15) | 394 (16) | final |
| Records | 359 (14), 384 (15) | 395 (16) | final |
| Sealed classes | 360 (15), 397 (16) | 409 (17) | final |
| Sequenced collections | none | 431 (21) | final |
| Record patterns | 405 (19), 432 (20) | 440 (21) | final |
| Pattern matching for `switch` | 406 (17), 420 (18), 427 (19), 433 (20) | 441 (21) | final |
| Unnamed variables and patterns | 443 (21) | 456 (22) | final |
| Module import declarations | 476 (23), 494 (24) | 511 (25) | final |
| Compact source files and instance `main` methods | 445 (21), 463 (22), 477 (23), 495 (24) | 512 (25) | final |
| Flexible constructor bodies | 447 (22), 482 (23), 492 (24) | 513 (25) | final |
| Primitive types in patterns, `instanceof` and `switch` | 455 (23), 488 (24), 507 (25); 530 (26) | none yet | preview (3rd, JEP 507), needs `--enable-preview` |
| String templates | 430 (21), 459 (22) | none: 465 "Preview Removed" is Closed / Withdrawn ("removed it from JDK 23") | absent |

Process JEPs: JEP 3 (JDK release process) and JEP 12 (preview features) are "Active"; JEP 11 defines incubator modules. Sources: https://openjdk.org/jeps/3 , https://openjdk.org/jeps/11 , https://openjdk.org/jeps/12 , and https://openjdk.org/jeps/<number> for each JEP in the table.

### HotSpot object layout (from openjdk.org JEP pages and the JDK 25 release notes, checked 2026-12-03)

| Feature | JEP / issue | JDK 21 | JDK 24 | JDK 25 (latest LTS) | JDK 27 (latest release) |
|---|---|---|---|---|---|
| Compact object headers (`-XX:+UseCompactObjectHeaders`) | 450 (Experimental, Closed/Delivered, release 24) -> 519 (product, Closed/Delivered, release 25; non-goal: making it the default) -> 534 (default layout, Closed/Delivered, release 27; old layout not removed) | n/a | experimental, off by default, needs `-XX:+UnlockExperimentalVMOptions` | product option, off by default (lab: `UseCompactObjectHeaders = false {default}` on 25.0.5.1) | on by default |
| `-XX:UseCompressedClassPointers` option | JDK-8350753 (fix version 25) | product option | product option | deprecated ("will be removed in a future Java version"); lab: warning "Option UseCompressedClassPointers was deprecated in version 25.0" | not re-read |

Sources: https://openjdk.org/jeps/450 , https://openjdk.org/jeps/519 , https://openjdk.org/jeps/534 , https://www.oracle.com/java/technologies/javase/25-relnote-issues.html#JDK-8350753 . Lab: `labs/jvm/.../m08/s02/CompressedPointerFlagsTest` (SEC-M08-02).

### Garbage collector JEPs (from openjdk.org JEP pages, checked 2026-12-07)

Each JEP's Status and Release fields were read from its page on 2026-12-07 (SEC-M09-04); every JEP below is "Closed / Delivered". Later M09 tasks append rows here only.

| JEP | Title | Release | JDK 25 (latest LTS) |
|---|---|---|---|
| 189 | Shenandoah: A Low-Pause-Time Garbage Collector (Experimental) | 12 | experimental collector; superseded by 379 |
| 192 | String Deduplication in G1 | 8u20 | `-XX:+UseStringDeduplication` (off by default) works with every collector in 25 (lab), though the man page still says G1 only; row read 2026-12-08 (SEC-M09-05) |
| 248 | Make G1 the Default Garbage Collector | 9 | G1 default on server-class machines; Parallel was the default before |
| 291 | Deprecate the Concurrent Mark Sweep (CMS) Garbage Collector | 9 | CMS deprecated |
| 307 | Parallel Full GC for G1 | 10 | G1's fallback full GC is parallel; read 2026-12-08 (SEC-M09-05) |
| 318 | Epsilon: A No-Op Garbage Collector (Experimental) | 11 | still experimental in 25 (`-XX:+UnlockExperimentalVMOptions`; lab) |
| 333 | ZGC: A Scalable Low-Latency Garbage Collector (Experimental) | 11 | experimental; superseded by 377 |
| 344 | Abortable Mixed Collections for G1 | 12 | mixed collections have an optional part of the collection set; read 2026-12-08 (SEC-M09-05) |
| 346 | Promptly Return Unused Committed Memory from G1 | 12 | `G1PeriodicGCInterval` (0 = off by default); read 2026-12-08 (SEC-M09-05) |
| 363 | Remove the Concurrent Mark Sweep (CMS) Garbage Collector | 14 | removed; in 14 the flag warned and fell back to the default, in 25 it is unrecognized (lab) |
| 366 | Deprecate the ParallelScavenge + SerialOld GC Combination | 14 | deprecated `UseParallelOldGC`; unrecognized in 25 (lab) |
| 377 | ZGC: A Scalable Low-Latency Garbage Collector (Production) | 15 | product |
| 379 | Shenandoah: A Low-Pause-Time Garbage Collector (Production) | 15 | product (only in builds that include it) |
| 423 | Region Pinning for G1 | 22 | pinned regions instead of disabling GC in JNI critical regions; read 2026-12-08 (SEC-M09-05) |
| 439 | Generational ZGC | 21 | generational mode added |
| 474 | ZGC: Generational Mode by Default | 23 | generational default; `ZGenerational` deprecated |
| 490 | ZGC: Remove the Non-Generational Mode | 24 | only mode; `ZGenerational` obsolete, ignored with a warning in 25 (lab) |
| 521 | Generational Shenandoah | 25 | generational mode is a product option; single generation stays the default |
| 522 | G1 GC: Improve Throughput by Reducing Synchronization | 26 (not LTS) | not in 25 |
| 523 | Make G1 the Default Garbage Collector in All Environments | 27 (not LTS) | not in 25: a non-server-class JVM still selects Serial (lab) |
| 351 | ZGC: Uncommit Unused Memory | 13 | `ZUncommit` on, `ZUncommitDelay` 300 s by default (lab); never below `-Xms`; row read 2026-12-08 (SEC-M09-06) |
| 376 | ZGC: Concurrent Thread-Stack Processing | 16 | thread stacks processed concurrently (stack watermark barrier); row read 2026-12-08 (SEC-M09-06) |
| 404 | Generational Shenandoah (Experimental) | 24 | experimental mode; superseded by 521; row read 2026-12-08 (SEC-M09-06) |

Sources: https://openjdk.org/jeps/189 , https://openjdk.org/jeps/248 , https://openjdk.org/jeps/291 , https://openjdk.org/jeps/318 , https://openjdk.org/jeps/333 , https://openjdk.org/jeps/363 , https://openjdk.org/jeps/366 , https://openjdk.org/jeps/377 , https://openjdk.org/jeps/379 , https://openjdk.org/jeps/439 , https://openjdk.org/jeps/474 , https://openjdk.org/jeps/490 , https://openjdk.org/jeps/521 , https://openjdk.org/jeps/522 , https://openjdk.org/jeps/523 . Lab: `labs/jvm/.../m09/s04/CollectorSelectionTest`, `labs/jvm/.../m09/s03/AlgorithmLogsTest`. , https://openjdk.org/jeps/192 , https://openjdk.org/jeps/307 , https://openjdk.org/jeps/344 , https://openjdk.org/jeps/346 , https://openjdk.org/jeps/423 , https://openjdk.org/jeps/351 , https://openjdk.org/jeps/376 , https://openjdk.org/jeps/404

### Native interop JEPs (from openjdk.org JEP pages, checked 2026-12-04)

Each JEP's Status and Release fields were read from its page on 2026-12-04 (SEC-M08-08).

| Feature | JEPs: incubator or preview rounds (release) | Final JEP (release) | JDK 21 | JDK 25 (latest LTS) |
|---|---|---|---|---|
| Foreign Function & Memory API (`java.lang.foreign`) | 370 (14), 383 (15), 393 (16) memory access and 389 (16) linker, incubators; 412 (17), 419 (18) incubators; 424 (19), 434 (20), 442 (21) previews | 454 (22) | preview (3rd, JEP 442), needs `--enable-preview` | final; restricted methods warn without `--enable-native-access` (lab: `m08/s08/NativeAccessTest`) |
| Native access restrictions for JNI (`--illegal-native-access`) | none | 472 "Prepare to Restrict the Use of JNI" (24) | n/a: JNI unrestricted | `warn` is the default (`allow`, `warn`, `deny`; `java` man page 25 says `deny` becomes the default in a future release) |
| `sun.misc.Unsafe` memory-access methods | none | 471 deprecated for removal (23); 498 warning on first use (24) | usable, no warning | deprecated for removal, warns on first use (`--sun-misc-unsafe-memory-access=warn`; observed 2026-12-04 on 25.0.5.1: `WARNING: A terminally deprecated method in sun.misc.Unsafe has been called`) |

Sources: https://openjdk.org/jeps/370 , https://openjdk.org/jeps/383 , https://openjdk.org/jeps/389 , https://openjdk.org/jeps/393 , https://openjdk.org/jeps/412 , https://openjdk.org/jeps/419 , https://openjdk.org/jeps/424 , https://openjdk.org/jeps/434 , https://openjdk.org/jeps/442 , https://openjdk.org/jeps/454 , https://openjdk.org/jeps/471 , https://openjdk.org/jeps/472 , https://openjdk.org/jeps/498 , https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#standard-options-for-java .

### JIT, start-up and diagnostics JEPs (from openjdk.org JEP pages, checked 2026-12-11)

Each JEP's Status and Release fields were read from its page on 2026-12-11 (SEC-M10-01). Later M10 tasks append rows here only.

| JEP | Title | Status (page) | Release | JDK 25 (latest LTS) |
|---|---|---|---|---|
| 165 | Compiler Control | Closed / Delivered | 9 | compiler directives (`-XX:CompilerDirectivesFile`, `jcmd Compiler.directives_add`) available |
| 197 | Segmented Code Cache | Closed / Delivered | 9 | code cache split into non-method, profiled and non-profiled heaps when tiered compilation is on and `ReservedCodeCacheSize` ≥ 240 MB (`java` man page 25; lab `m10/s01/CodeCacheTest`) |
| 295 | Ahead-of-Time Compilation (`jaotc`) | Closed / Delivered | 9 | removed by 410; the JEP calls AOT compilation "experimental and not supported in JDK 9" |
| 317 | Experimental Java-Based JIT Compiler (Graal) | Closed / Delivered | 10 | removed by 410 (Linux/x64 only while it existed) |
| 410 | Remove the Experimental AOT and JIT Compiler | Closed / Delivered | 17 | `jaotc` and the Graal JIT gone; the experimental JVMCI interface is kept |
| 544 | Ahead-of-Time Code Compilation | Completed | 28 (not LTS) | not in 25; Version notes only |
| 310 | Application Class-Data Sharing | Closed / Delivered | 10 | application classes can be archived; the JEP's `-XX:+UseAppCDS` is an unrecognized option in 25 (observed 2026-12-11, SEC-M10-03) |
| 341 | Default CDS Archives | Closed / Delivered | 12 | `lib/server/classes.jsa` used by default (`-Xshare:auto`); `-Xshare:off` disables it (lab `m10/s03/CdsArchiveTest`) |
| 350 | Dynamic CDS Archives | Closed / Delivered | 13 | `-XX:ArchiveClassesAtExit` writes a top-layer archive (lab `m10/s03/CdsArchiveTest`) |
| 483 | Ahead-of-Time Class Loading & Linking | Closed / Delivered | 24 (not LTS) | AOT cache with `-XX:AOTMode=record`/`create` and `-XX:AOTCache`; JAR-only class path; refused cache → warning and run without it by default (lab `m10/s03/AotCacheTest`); the page notes `AOTMode=on` becomes `required` in 27 |
| 514 | Ahead-of-Time Command-Line Ergonomics | Closed / Delivered | 25 | one-step `-XX:AOTCacheOutput` (lab `m10/s03/AotCacheTest`) |
| 515 | Ahead-of-Time Method Profiling | Closed / Delivered | 25 | method profiles stored by the training run; the 25 man page still calls profiles future work (lab `m10/s03/AotProfileTest`) |
| 328 | Flight Recorder | Closed / Delivered | 11 | JFR in OpenJDK: `-XX:StartFlightRecording`, `jcmd JFR.*`, `jdk.jfr` API; `default.jfc` labelled "typically less than 1 % overhead", `profile.jfc` "typically around 2 %" (read 2026-12-12, SEC-M10-06; labs `m10/s06/*`) |
| 349 | JFR Event Streaming | Closed / Delivered | 14 | `RecordingStream`, `EventStream.openRepository`; buffers flushed to the repository once a second |
| 509 | JFR CPU-Time Profiling (Experimental) | Closed / Delivered | 25 | experimental, Linux only: `jdk.CPUTimeSample` off in both settings files, no unlock flag needed (events tagged `@Experimental`) |
| 518 | JFR Cooperative Sampling | Closed / Delivered | 25 | implementation change: stacks walked at the sampled thread's next safepoint from a recorded PC/SP; no new options |
| 520 | JFR Method Timing & Tracing | Closed / Delivered | 25 | `jdk.MethodTiming`, `jdk.MethodTrace`, `method-timing=`/`method-trace=` options (lab `m10/s06/MethodTimingTest`) |

Sources: https://openjdk.org/jeps/165 , https://openjdk.org/jeps/197 , https://openjdk.org/jeps/295 , https://openjdk.org/jeps/317 , https://openjdk.org/jeps/410 , https://openjdk.org/jeps/544 , https://openjdk.org/jeps/310 , https://openjdk.org/jeps/341 , https://openjdk.org/jeps/350 , https://openjdk.org/jeps/483 , https://openjdk.org/jeps/514 , https://openjdk.org/jeps/515 , https://openjdk.org/jeps/328 , https://openjdk.org/jeps/349 , https://openjdk.org/jeps/509 , https://openjdk.org/jeps/518 , https://openjdk.org/jeps/520 , https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#ahead-of-time-cache , https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-jit-compiler-options-for-java .

### Value-based classes and value objects (from openjdk.org JEP and release pages, checked 2026-11-08)

| Feature | JEP / issue | JDK 21 | JDK 25 (latest LTS) | JDK 27 (latest release) | JDK 28 (in development) |
|---|---|---|---|---|---|
| javac `synchronization` lint and HotSpot `-XX:DiagnoseSyncOnValueBasedClasses` | 390 (Closed/Delivered, release 16) | final | final (key `compiler.warn.attempt.to.synchronize.on.instance.of.value.based.class`, probed with javac 25.0.4.1) | final | final |
| Wrapper constructors (`new Integer(int)` and the other seven) | JEP 390 made them `forRemoval = true` in 16; JDK-8354338 (fix version 25) reverted that | `@Deprecated(since="9", forRemoval = true)` (JDK 21.0.7 `src.zip`) | `@Deprecated(since="9")` (JDK 25.0.4.1 `src.zip`) | not re-read | not re-read |
| Value objects (Project Valhalla) | 401 Value Objects (Preview), Status Integrated, Release 28 | n/a | n/a | n/a | preview (targeted; GA 2027-03-09 per the JDK 28 schedule) |

Sources: https://openjdk.org/jeps/390 , https://openjdk.org/jeps/401 , https://openjdk.org/projects/jdk/28/ , https://bugs.openjdk.org/browse/JDK-8354338 , https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/doc-files/ValueBased.html .

### OpenTelemetry
- Signals per spec status page (https://opentelemetry.io/docs/specs/status/): Tracing API/SDK/Protocol Stable; Metrics API Stable, SDK Mixed, Protocol Stable; Baggage API/SDK Stable; Logging Bridge API Stable, SDK Stable, Protocol Stable.
- Semantic conventions v1.44.0 (docs/*/README.md and *-spans.md in the repo, https://github.com/open-telemetry/semantic-conventions/tree/v1.44.0/docs):
  - HTTP: spans Stable; area README "Mixed".
  - Database: spans Stable; area README "Mixed".
  - Messaging: Development (spans page and README).
  - RPC: Release Candidate (spans page and README).
  - HTTP metrics (`docs/http/http-metrics.md`): page Mixed; `http.server.request.duration` and `http.client.request.duration` Stable, every other HTTP metric Development.
  - Database metrics (`docs/db/database-metrics.md`; the folder is `db`, not `database`): page Mixed; `db.client.operation.duration` Stable, every other `db.client.*` metric (returned rows, connection-pool metrics) Development.
  - Messaging metrics (`docs/messaging/messaging-metrics.md`): page Development, every metric Development.
  - RPC metrics (`docs/rpc/rpc-metrics.md`): page Release Candidate; `rpc.server.call.duration` and `rpc.client.call.duration` Release Candidate.
  - Metrics source: https://raw.githubusercontent.com/open-telemetry/semantic-conventions/v1.44.0/docs/ (checked 2026-10-25; v1.44.0 is still the latest release).
- Migration switch: `OTEL_SEMCONV_STABILITY_OPT_IN` is referenced by the semconv docs for transitioning between old and new attribute names.

## Installed on this machine

Read by running commands on this machine (not from the web):
- JDK 25.0.4.1 LTS (default, `java -version`, build date 2026-08-18), JDK 21.0.7, JDK 17.0.12 (all Oracle, `/usr/libexec/java_home -V`). Note: installed 25.0.4.1 is behind latest 25.0.5, 21.0.7 and 17.0.12 are not current patch levels (current patch levels not checked).
- Apache Maven 3.9.10 (Homebrew), behind latest 3.x 3.10.0 and 3.9.16.
- Node v26.10.0.
- Docker: Engine (server) 29.5.2, client 29.9.2 (Homebrew `/opt/homebrew/bin/docker`), running in Colima 0.10.3 (VM Ubuntu 24.04.4 LTS, kernel 6.8.0-117-generic, linux/arm64); read 2026-10-29 with `docker version --format '{{.Server.Version}}'`, `docker info` and `colima version`. The server is behind the latest Engine 29.9.2 in the table above.
- Maven was not otherwise run by this session.

## Open items

- Redis support/EOL dates: no vendor page read (redis.io/downloads returned 403 on 2026-10-25).
- Support/EOL policy cells marked UNVERIFIED, each because the project publishes no version support policy (checked 2026-10-29): MongoDB Java driver, Cassandra Java driver, Resilience4j, Testcontainers, Flyway (engine versions), Liquibase (open-source edition). Every other support cell cites a vendor page.
- Mongo/Cassandra/Kafka/RabbitMQ/Docker server release dates come from endoflife.date, GitHub releases or Maven Central upload dates, not vendor announcements.
- Spring Boot 4.1.2 manages old-ish versions (e.g. OTel 1.62.0 vs upstream 1.67.0, Kafka 4.2.2 vs 4.4.0, Flyway 12.4.0 vs 13.11.1, Mongo driver 5.8.1 vs 5.13.0). Labs use the managed values; the OTel agent/starter (2.33.0) are not Boot-managed and depend on the OTel API line they were built against (compatibility not checked).
- No Jenkins plugin dependency/compatibility check against LTS 2.580.1 was done beyond each plugin's required core version.
