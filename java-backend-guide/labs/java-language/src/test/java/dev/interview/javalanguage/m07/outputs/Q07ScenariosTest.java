package dev.interview.javalanguage.m07.outputs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.Period;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoField;
import java.time.temporal.ChronoUnit;
import java.time.temporal.UnsupportedTemporalTypeException;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.SimpleTimeZone;
import java.util.TimeZone;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// Q07.21 to Q07.25: the library, date-time and upgrade claims of the last question-bank chunk.
class Q07ScenariosTest {

    private static final List<String> ECHOED_OPTION_VARIABLES =
            List.of("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS");
    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final LocalTime RUN_AT = LocalTime.of(2, 30);
    private static final String PROBE = Q07_25.class.getName();
    private static final String NOT_OPEN = "elementData: InaccessibleObjectException: Unable to make field transient"
            + " java.lang.Object[] java.util.ArrayList.elementData accessible: module java.base does not"
            + " \"opens java.util\" to unnamed module @";

    @Test
    @DisplayName("Q07.21 · the exact methods throw where the plain operators and abs wrap")
    void q07_21_exactMethods() {
        assertThat(Math.abs(Integer.MIN_VALUE)).isEqualTo(Integer.MIN_VALUE);
        assertThatThrownBy(() -> Math.absExact(Long.MIN_VALUE))
                .isInstanceOf(ArithmeticException.class)
                .hasMessage("Overflow to represent absolute value of Long.MIN_VALUE");
        assertThat(Integer.MIN_VALUE / -1).isEqualTo(Integer.MIN_VALUE);
        assertThatThrownBy(() -> Math.floorDivExact(Integer.MIN_VALUE, -1))
                .isInstanceOf(ArithmeticException.class)
                .hasMessage("integer overflow");
        assertThat(Math.ceilDivExact(7, 2)).isEqualTo(4);
        assertThatThrownBy(() -> Math.multiplyExact(Long.MAX_VALUE, 2))
                .isInstanceOf(ArithmeticException.class)
                .hasMessage("long overflow");
    }

    @Test
    @DisplayName("Q07.21 · Java 25 adds powExact and the unsigned exact multiplications")
    void q07_21_java25ExactMethods() {
        assertThat(Math.powExact(2, 30)).isEqualTo(1_073_741_824);
        assertThatThrownBy(() -> Math.powExact(2, 31))
                .isInstanceOf(ArithmeticException.class)
                .hasMessage("integer overflow");
        assertThat(Integer.toUnsignedString(Math.unsignedMultiplyExact(65_536, 65_535)))
                .isEqualTo("4294901760");
        assertThatThrownBy(() -> Math.unsignedMultiplyExact(65_536, 65_536))
                .isInstanceOf(ArithmeticException.class)
                .hasMessage("unsigned integer overflow");
    }

    @Test
    @DisplayName("Q07.22 · Calendar.getInstance follows the locale: in th-TH the YEAR field is 2569 for 2026")
    void q07_22_calendarTypeDependsOnLocale() {
        Date july2026 = Date.from(Instant.parse("2026-07-01T12:00:00Z"));
        Calendar us = Calendar.getInstance(TimeZone.getTimeZone("UTC"), Locale.US);
        Calendar thai = Calendar.getInstance(TimeZone.getTimeZone("UTC"), Locale.of("th", "TH"));
        us.setTime(july2026);
        thai.setTime(july2026);

        assertThat(us.getCalendarType()).isEqualTo("gregory");
        assertThat(us.get(Calendar.YEAR)).isEqualTo(2026);
        assertThat(thai.getCalendarType()).isEqualTo("buddhist");
        assertThat(thai.get(Calendar.YEAR)).isEqualTo(2569);
        assertThat(Calendar.getInstance(Locale.forLanguageTag("ja-JP-u-ca-japanese"))
                        .getCalendarType())
                .isEqualTo("japanese");
    }

    @Test
    @DisplayName("Q07.22 · a SimpleTimeZone applies today's rule to 1979; the tz database knows Berlin had no DST")
    void q07_22_simpleTimeZoneHasNoHistory() {
        SimpleTimeZone todaysRule = new SimpleTimeZone(
                3_600_000,
                "Berlin-today",
                Calendar.MARCH,
                -1,
                Calendar.SUNDAY,
                7_200_000,
                Calendar.OCTOBER,
                -1,
                Calendar.SUNDAY,
                10_800_000,
                3_600_000);
        Instant july1979 = Instant.parse("1979-07-01T12:00:00Z");

        assertThat(todaysRule.getOffset(Date.from(july1979).getTime())).isEqualTo(7_200_000);
        assertThat(BERLIN.getRules().getOffset(july1979)).isEqualTo(ZoneOffset.ofHours(1));
        assertThat(TimeZone.getTimeZone(BERLIN).toZoneId()).isEqualTo(BERLIN);
    }

    @Test
    @DisplayName("Q07.23 · an Instant has no calendar fields, and Duration cannot measure dates")
    void q07_23_instantAndDurationLimits() {
        assertThatThrownBy(() -> Instant.EPOCH.get(ChronoField.YEAR))
                .isInstanceOf(UnsupportedTemporalTypeException.class)
                .hasMessage("Unsupported field: Year");
        assertThatThrownBy(() -> Instant.EPOCH.plus(1, ChronoUnit.MONTHS))
                .isInstanceOf(UnsupportedTemporalTypeException.class)
                .hasMessage("Unsupported unit: Months");
        assertThatThrownBy(() -> Duration.between(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 2)))
                .isInstanceOf(UnsupportedTemporalTypeException.class)
                .hasMessage("Unsupported unit: Seconds");
        assertThat(Period.between(LocalDate.of(2026, 1, 31), LocalDate.of(2026, 3, 1)))
                .isEqualTo(Period.of(0, 1, 1));
    }

    @Test
    @DisplayName("Q07.23 · the same instant at two offsets: equals is false, isEqual is true")
    void q07_23_offsetEqualsVersusIsEqual() {
        OffsetDateTime utc = OffsetDateTime.of(2026, 7, 1, 12, 0, 0, 0, ZoneOffset.UTC);
        OffsetDateTime plusTwo = utc.withOffsetSameInstant(ZoneOffset.ofHours(2));

        assertThat(utc.equals(plusTwo)).isFalse();
        assertThat(utc.isEqual(plusTwo)).isTrue();
        assertThat(utc.toInstant()).isEqualTo(plusTwo.toInstant());
    }

    @Test
    @DisplayName("Q07.24 · a wall-clock trigger at 02:30 Berlin skips March 29 and fires twice on October 25")
    void q07_24_wallClockTriggerAcrossDstChanges() {
        Map<LocalDate, List<Instant>> spring =
                firingsByLocalDate(BERLIN, "2026-03-27T00:00:00Z", "2026-03-31T00:00:00Z");
        Map<LocalDate, List<Instant>> autumn =
                firingsByLocalDate(BERLIN, "2026-10-23T00:00:00Z", "2026-10-27T00:00:00Z");

        assertThat(spring)
                .containsOnlyKeys(LocalDate.of(2026, 3, 27), LocalDate.of(2026, 3, 28), LocalDate.of(2026, 3, 30));
        assertThat(autumn.get(LocalDate.of(2026, 10, 25)))
                .containsExactly(Instant.parse("2026-10-25T00:30:00Z"), Instant.parse("2026-10-25T01:30:00Z"));
        assertThat(autumn.values()).filteredOn(runs -> runs.size() != 1).hasSize(1);
    }

    @Test
    @DisplayName("Q07.24 · in UTC the same trigger fires once a day, which is why tests on UTC servers pass")
    void q07_24_utcHasNoDstChanges() {
        Map<LocalDate, List<Instant>> spring =
                firingsByLocalDate(ZoneOffset.UTC, "2026-03-27T00:00:00Z", "2026-03-31T00:00:00Z");
        Map<LocalDate, List<Instant>> autumn =
                firingsByLocalDate(ZoneOffset.UTC, "2026-10-23T00:00:00Z", "2026-10-27T00:00:00Z");

        assertThat(spring)
                .hasSize(4)
                .allSatisfy((date, runs) -> assertThat(runs).hasSize(1));
        assertThat(autumn)
                .hasSize(4)
                .allSatisfy((date, runs) -> assertThat(runs).hasSize(1));
    }

    @Test
    @DisplayName("Q07.24 · one run instant per business date: the gap moves it to 03:30, the overlap takes +02:00")
    void q07_24_runInstantPerBusinessDate() {
        assertThat(Q07_24.runInstant(LocalDate.of(2026, 3, 29), RUN_AT, BERLIN))
                .isEqualTo(Instant.parse("2026-03-29T01:30:00Z"));
        assertThat(ZonedDateTime.ofInstant(Q07_24.runInstant(LocalDate.of(2026, 3, 29), RUN_AT, BERLIN), BERLIN)
                        .toLocalTime())
                .isEqualTo(LocalTime.of(3, 30));
        assertThat(Q07_24.runInstant(LocalDate.of(2026, 10, 25), RUN_AT, BERLIN))
                .isEqualTo(Instant.parse("2026-10-25T00:30:00Z"));
        assertThat(Q07_24.runInstant(LocalDate.of(2026, 10, 26), RUN_AT, BERLIN))
                .isEqualTo(Instant.parse("2026-10-26T01:30:00Z"));
    }

    @Test
    @DisplayName("Q07.24 · the ledger runs a business date once, and a failed run can be retried")
    void q07_24_ledgerRunsEachBusinessDateOnce() {
        Q07_24.BillingRunLedger ledger = new Q07_24.BillingRunLedger();
        AtomicInteger runs = new AtomicInteger();
        LocalDate businessDate = LocalDate.of(2026, 10, 24);

        assertThat(ledger.runOnce(businessDate, runs::incrementAndGet)).isTrue();
        assertThat(ledger.runOnce(businessDate, runs::incrementAndGet)).isFalse();
        assertThat(runs).hasValue(1);

        LocalDate failing = LocalDate.of(2026, 10, 25);
        assertThatThrownBy(() -> ledger.runOnce(failing, () -> {
                    throw new IllegalStateException("payment provider down");
                }))
                .hasMessage("payment provider down");
        assertThat(ledger.runOnce(failing, runs::incrementAndGet)).isTrue();
        assertThat(runs).hasValue(2);
    }

    @Test
    @DisplayName("Q07.25 · deep reflection into java.util fails on the class path; sun.misc stays open")
    void q07_25_classPathWithoutOpens() throws Exception {
        Launch launch = runJava(List.of("-cp", codeSource().toString(), PROBE));

        assertThat(launch.exitCode()).isZero();
        assertThat(launch.lines().get(0)).startsWith(NOT_OPEN);
        assertThat(launch.lines().get(1)).isEqualTo("theUnsafe: accessible");
    }

    @Test
    @DisplayName("Q07.25 · --add-opens fixes it; --illegal-access=permit is ignored with a warning")
    void q07_25_addOpensAndIllegalAccess() throws Exception {
        String classPath = codeSource().toString();
        Launch opened = runJava(List.of("--add-opens", "java.base/java.util=ALL-UNNAMED", "-cp", classPath, PROBE));
        Launch permit = runJava(List.of("--illegal-access=permit", "-cp", classPath, PROBE));

        assertThat(opened.lines()).containsExactly("elementData: accessible", "theUnsafe: accessible");
        assertThat(permit.lines())
                .anyMatch(line -> line.endsWith("Ignoring option --illegal-access=permit; support was removed in 17.0"))
                .anyMatch(line -> line.startsWith(NOT_OPEN));
    }

    @Test
    @DisplayName("Q07.25 · Add-Opens in the manifest works only for the JAR started with -jar")
    void q07_25_addOpensManifestAttribute(@TempDir Path dir) throws Exception {
        Path jar = executableJar(dir.resolve("app.jar"));

        Launch asExecutable = runJava(List.of("-jar", jar.toString()));
        Launch onClassPath = runJava(List.of("-cp", jar.toString(), PROBE));

        assertThat(asExecutable.lines()).containsExactly("elementData: accessible", "theUnsafe: accessible");
        assertThat(onClassPath.lines().get(0)).startsWith(NOT_OPEN);
    }

    private static Map<LocalDate, List<Instant>> firingsByLocalDate(ZoneId zone, String from, String to) {
        return Q07_24.wallClockFirings(RUN_AT, zone, Instant.parse(from), Instant.parse(to)).stream()
                .collect(Collectors.groupingBy(
                        instant -> LocalDate.ofInstant(instant, zone), TreeMap::new, Collectors.toList()));
    }

    private static Path codeSource() throws URISyntaxException {
        return Path.of(
                Q07_25.class.getProtectionDomain().getCodeSource().getLocation().toURI());
    }

    private static Path executableJar(Path jar) throws IOException, URISyntaxException {
        Manifest manifest = new Manifest();
        Attributes main = manifest.getMainAttributes();
        main.put(Attributes.Name.MANIFEST_VERSION, "1.0");
        main.put(Attributes.Name.MAIN_CLASS, PROBE);
        main.put(new Attributes.Name("Add-Opens"), "java.base/java.util");
        String entry = PROBE.replace('.', '/') + ".class";
        try (OutputStream file = Files.newOutputStream(jar);
                JarOutputStream out = new JarOutputStream(file, manifest)) {
            out.putNextEntry(new JarEntry(entry));
            out.write(Files.readAllBytes(codeSource().resolve(entry)));
            out.closeEntry();
        }
        return jar;
    }

    private record Launch(int exitCode, List<String> lines) {}

    // Starts the JDK's java launcher without the container's echoed option variables.
    private static Launch runJava(List<String> arguments) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        command.addAll(arguments);
        ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true);
        builder.environment().keySet().removeAll(ECHOED_OPTION_VARIABLES);
        Process process = builder.start();
        if (!process.waitFor(60, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new IllegalStateException("java " + arguments + " did not finish in 60 s");
        }
        List<String> lines = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8)
                .lines()
                .toList();
        return new Launch(process.exitValue(), lines);
    }
}
