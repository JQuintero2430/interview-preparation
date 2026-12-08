package dev.interview.jvm.m09.s08;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

// Child-JVM main (Linux): prints the process's resident set size, "rss_kb=<n>", read from /proc/self/status,
// so a test can compare what -XX:+AlwaysPreTouch does to the memory a JVM really holds right after start-up.
public final class ResidentMemoryProbe {

    private ResidentMemoryProbe() {}

    public static void main(String[] args) throws IOException {
        String rss = Files.readAllLines(Path.of("/proc/self/status")).stream()
                .filter(line -> line.startsWith("VmRSS:"))
                .map(line -> line.replaceAll("\\D", ""))
                .findFirst()
                .orElseThrow();
        System.out.println("rss_kb=" + rss);
    }
}
