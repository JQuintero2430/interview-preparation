package dev.interview.jvm.support;

import dev.interview.testsupport.ChildJvm;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

// Starts a child JVM with -XX:+PrintFlagsFinal and parses the table it prints, so tests read a flag's final value
// and its origin ({default}, {ergonomic}, {command line}) exactly as HotSpot reports them. Created by SEC-M08-01.
public final class PrintedFlags {

    // Example line: "     intx ThreadStackSize                          = 1024              {pd product} {default}"
    private static final Pattern LINE =
            Pattern.compile("^\\s*\\S+\\s+(\\w+)\\s+:?=\\s+(\\S*)\\s+\\{[^}]*}\\s+\\{([^}]*)}");

    private PrintedFlags() {}

    public record Flag(String name, String value, String origin) {}

    public static Map<String, Flag> of(List<String> jvmOptions) throws IOException, InterruptedException {
        List<String> options = new ArrayList<>(jvmOptions);
        options.add("-XX:+PrintFlagsFinal");
        ChildJvm.Result result = ChildJvm.run(NoOpMain.class.getName(), options, List.of());
        if (result.exitCode() != 0) {
            throw new IllegalStateException("child JVM failed: " + result.lines());
        }
        return parse(result.lines());
    }

    static Map<String, Flag> parse(List<String> lines) {
        return lines.stream()
                .map(LINE::matcher)
                .filter(Matcher::find)
                .map(m -> new Flag(m.group(1), m.group(2), m.group(3)))
                .collect(Collectors.toMap(Flag::name, flag -> flag, (first, second) -> first));
    }

    public static final class NoOpMain {

        private NoOpMain() {}

        public static void main(String[] args) {
            // Nothing to do: the JVM prints its flags before main runs.
        }
    }
}
