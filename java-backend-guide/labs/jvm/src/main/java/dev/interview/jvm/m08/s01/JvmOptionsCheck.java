package dev.interview.jvm.m08.s01;

import java.util.List;
import java.util.Map;
import java.util.Optional;

// Flags the permanent-generation options that a Java 8-era start script may still pass. JDK 8 ignored them with a
// warning, JDK 16 still accepted them as obsolete, and since JDK 17 the JVM refuses to start with them.
public final class JvmOptionsCheck {

    public record Finding(String option, String replacementFlag) {}

    // The java man page of JDK 17 names the option that superseded each one.
    private static final Map<String, String> PERM_GEN_REPLACEMENTS =
            Map.of("-XX:PermSize=", "-XX:MetaspaceSize=", "-XX:MaxPermSize=", "-XX:MaxMetaspaceSize=");

    private JvmOptionsCheck() {}

    public static List<Finding> check(List<String> jvmOptions) {
        return jvmOptions.stream()
                .map(JvmOptionsCheck::findingFor)
                .flatMap(Optional::stream)
                .toList();
    }

    private static Optional<Finding> findingFor(String option) {
        return PERM_GEN_REPLACEMENTS.entrySet().stream()
                .filter(entry -> option.startsWith(entry.getKey()))
                .map(entry -> new Finding(option, entry.getValue()))
                .findFirst();
    }
}
