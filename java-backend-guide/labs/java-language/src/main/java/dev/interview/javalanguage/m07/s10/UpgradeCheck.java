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
