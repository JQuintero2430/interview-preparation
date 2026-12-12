package dev.interview.jvm.m10.s07;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Reads one thread's entry out of a jcmd Thread.print dump. An entry starts with the quoted thread name and ends
// before the next line that starts with a quote (the next thread); with -l it contains a blank line before
// "Locked ownable synchronizers:". The trailing deadlock section repeats thread names, but only after the entries,
// so the first match is the entry.
final class DumpEntries {

    private static final Pattern NID = Pattern.compile(" nid=(\\d+) ");
    private static final Pattern OS_ID = Pattern.compile("^\"[^\"]+\" #\\d+ \\[(\\d+)\\]");

    private DumpEntries() {}

    static List<String> entry(List<String> dump, String threadName) {
        String header = "\"" + threadName + "\" #";
        int start = -1;
        for (int i = 0; i < dump.size() && start < 0; i++) {
            if (dump.get(i).startsWith(header)) {
                start = i;
            }
        }
        if (start < 0) {
            return List.of();
        }
        List<String> entry = new ArrayList<>();
        entry.add(dump.get(start));
        for (int i = start + 1; i < dump.size() && !dump.get(i).startsWith("\""); i++) {
            entry.add(dump.get(i));
        }
        return entry;
    }

    // The text after "java.lang.Thread.State: ", for example "BLOCKED (on object monitor)".
    static String state(List<String> entry) {
        return entry.stream()
                .filter(line -> line.contains("java.lang.Thread.State: "))
                .map(line -> line.substring(line.indexOf(": ") + 2))
                .findFirst()
                .orElseThrow();
    }

    // The address of the first lock line that starts with the given wording ("waiting to lock", "locked", ...).
    static String lockAddress(List<String> entry, String wording) {
        Pattern line = Pattern.compile("^\\t- " + Pattern.quote(wording) + " +<(0x[0-9a-f]+)>");
        return entry.stream()
                .map(line::matcher)
                .filter(Matcher::find)
                .map(m -> m.group(1))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no '" + wording + "' line in " + entry));
    }

    static long nid(List<String> entry) {
        Matcher m = NID.matcher(entry.getFirst());
        return m.find() ? Long.parseLong(m.group(1)) : -1;
    }

    static long osThreadId(List<String> entry) {
        Matcher m = OS_ID.matcher(entry.getFirst());
        return m.find() ? Long.parseLong(m.group(1)) : -1;
    }
}
