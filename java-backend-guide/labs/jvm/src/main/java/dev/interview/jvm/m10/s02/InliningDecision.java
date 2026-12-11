package dev.interview.jvm.m10.s02;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Inlining decisions from -XX:+UnlockDiagnosticVMOptions -XX:+PrintInlining (HotSpot 25).
// One line per call site: "@ <bci>   <callee> (<n> bytes)   <decision>", followed, when C2 tried more than one
// callee at the same site (a devirtualized call), by "callee changed to  <callee> (<n> bytes)   <decision>" for each
// further attempt and by type-profile notes that start with "\->" (InlinePrinter in printinlining.cpp).
// Example: "@ 5   Probe::big (384 bytes)   failed to inline: hot method too big"
// C2 words a success "inline (hot)" (or another reason such as "accessor"), C1 "inline"; an intrinsic reads
// "intrinsic" or "(intrinsic)", and every refusal "failed to inline: <reason>".
public record InliningDecision(int bci, String callee, int bytes, String message) {

    private static final Pattern SITE = Pattern.compile("^\\s*@ (\\d+)\\s+(.*)$");
    private static final Pattern ATTEMPT = Pattern.compile("^\\s*(\\S+) \\((\\d+) bytes\\)\\s*(.*)$");
    private static final String NEXT_ATTEMPT = "callee changed to ";
    private static final String NOTE_SEPARATOR = "   ";
    private static final String PROFILE_NOTE = "\\->";
    private static final String FAILURE_PREFIX = "failed to inline";

    public static List<InliningDecision> parse(String line) {
        Matcher site = SITE.matcher(line);
        if (!site.matches()) {
            return List.of();
        }
        int bci = Integer.parseInt(site.group(1));
        List<InliningDecision> decisions = new ArrayList<>();
        for (String attempt : site.group(2).split(NEXT_ATTEMPT)) {
            Matcher matcher = ATTEMPT.matcher(attempt);
            String message = matcher.matches() ? decisionOnly(matcher.group(3)) : "";
            if (!message.isEmpty()) {
                decisions.add(new InliningDecision(bci, matcher.group(1), Integer.parseInt(matcher.group(2)), message));
            }
        }
        return decisions;
    }

    public static List<InliningDecision> forCallee(List<String> lines, String callee) {
        return lines.stream()
                .flatMap(line -> parse(line).stream())
                .filter(decision -> decision.callee().equals(callee))
                .toList();
    }

    public boolean inlined() {
        return !message.startsWith(FAILURE_PREFIX);
    }

    public boolean intrinsic() {
        return inlined() && message.contains("intrinsic");
    }

    // The decision is the text before the first note; a type-profile note alone is not a decision.
    private static String decisionOnly(String text) {
        int notes = text.indexOf(NOTE_SEPARATOR);
        String decision = (notes < 0 ? text : text.substring(0, notes)).strip();
        return decision.startsWith(PROFILE_NOTE) ? "" : decision;
    }
}
