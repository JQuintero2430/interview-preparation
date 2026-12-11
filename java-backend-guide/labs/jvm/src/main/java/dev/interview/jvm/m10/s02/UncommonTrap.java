package dev.interview.jvm.m10.s02;

import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// One line of -Xlog:deoptimization=debug, in the format of HotSpot 25 Deoptimization's log_deopt:
// "cid=<id> [osr] level=<tier> <method> trap_bci=<bci> [osr_bci=<bci>] <reason> <action> pc=... relative_pc=...".
// Example: "cid=   4     level=4 Probe.classify(I)I trap_bci=1 unstable_if reinterpret pc=0x... relative_pc=0x..."
public record UncommonTrap(
        int compileId, boolean osr, int level, String method, int trapBci, String reason, String action) {

    private static final Pattern LINE = Pattern.compile("\\[deoptimization\\] cid=\\s*(\\d+) (osr|   ) level=(\\d) "
            + "(\\S+) trap_bci=(\\d+) (?:osr_bci=\\d+ )?(\\w+) (\\w+) pc=");

    public static Optional<UncommonTrap> parse(String line) {
        Matcher matcher = LINE.matcher(line);
        if (!matcher.find()) {
            return Optional.empty();
        }
        return Optional.of(new UncommonTrap(
                Integer.parseInt(matcher.group(1)),
                matcher.group(2).equals("osr"),
                Integer.parseInt(matcher.group(3)),
                matcher.group(4),
                Integer.parseInt(matcher.group(5)),
                matcher.group(6),
                matcher.group(7)));
    }

    // methodName is "<class>.<method>" without the signature, for example "Probe.classify".
    public static List<UncommonTrap> inMethod(List<String> lines, String methodName) {
        return lines.stream()
                .flatMap(line -> parse(line).stream())
                .filter(trap -> trap.method().startsWith(methodName + "("))
                .toList();
    }
}
