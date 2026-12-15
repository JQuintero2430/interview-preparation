package dev.interview.jvm.m10.ex2;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalLong;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BiConsumer;
import java.util.function.BiPredicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

// Reads the text of `jcmd <pid> Thread.print [-l]` or `jstack [-l] <pid>` line by line. Each line is tried against
// the rules of the section the parser is in (a Strategy table: pattern -> action); the first rule whose pattern
// matches the whole line applies. A line no rule accepts is counted and skipped, so a format the parser does not know
// costs a count in the report, never the report itself.
final class DumpParser {

    private enum Section {
        THREADS,
        DEADLOCK_SUMMARY,
        DEADLOCK_STACKS
    }

    private record Rule(Pattern pattern, BiPredicate<DumpParser, Matcher> action) {

        static Rule of(String regex, BiPredicate<DumpParser, Matcher> action) {
            return new Rule(Pattern.compile(regex), action);
        }

        static Rule known(String regex) {
            return of(regex, (parser, match) -> true);
        }
    }

    private static final List<Rule> ANYWHERE = List.of(
            Rule.of("Found one Java-level deadlock:", DumpParser::startCycle), Rule.known("\\s*"), Rule.known("=+"));

    private static final Map<Section, List<Rule>> RULES = Map.of(
            Section.THREADS,
            List.of(
                    Rule.of("\"(.*)\" (?:#(\\d+) )?.*?\\bnid=(0x[0-9a-f]+|\\d+)\\b.*", DumpParser::startThread),
                    Rule.of(" +java\\.lang\\.Thread\\.State: ([A-Z_]+)(?: \\(.*\\))?", DumpParser::state),
                    Rule.of("\tat (.+)", DumpParser::frame),
                    Rule.of(
                            "\t- (locked|waiting to lock|waiting on|waiting to re-lock in wait\\(\\)|parking to wait for)"
                                    + " +<(0x[0-9a-f]+)> \\(a (.+)\\)",
                            DumpParser::lockLine),
                    Rule.of("\t- <(0x[0-9a-f]+)> \\(a (.+)\\)", DumpParser::ownedSynchronizer),
                    Rule.known("\t- None"),
                    Rule.known("\t- eliminated .+"),
                    Rule.known("\t- waiting on the Class initialization monitor for .+"),
                    Rule.known("\t- .+ <no object reference available>"),
                    Rule.known(" +Locked ownable synchronizers:"),
                    Rule.known(" +Carrying virtual thread #\\d+"), // a carrier: no state line
                    Rule.known(" +(?:Compiling: .+|No compile task)"), // compiler threads
                    Rule.known("\\d+:"), // jcmd: the target's pid
                    Rule.known("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}"), // jstack: the time of the dump
                    Rule.known("Full thread dump .+"),
                    Rule.known(" +JDK version: .+"),
                    Rule.known("Threads class SMR info:"),
                    Rule.known("_\\w+=.*"),
                    Rule.known("(?:0x[0-9a-f]+,? ?)+"),
                    Rule.known("\\}"),
                    Rule.known("JNI global refs: .+")),
            Section.DEADLOCK_SUMMARY,
            List.of(
                    Rule.of("\"(.+)\":", DumpParser::cycleMember),
                    Rule.known("  \\S.*"), // "waiting to lock monitor ...", "which is held by ..."
                    Rule.of("Java stack information for the threads listed above:", DumpParser::startCycleStacks)),
            Section.DEADLOCK_STACKS,
            List.of(
                    Rule.known("\".+\":"),
                    Rule.known("\tat .+"),
                    Rule.known("\t- .+"),
                    Rule.known("Found \\S+ deadlocks?\\.")));

    // What each lock-line wording means for the thread: one map entry per wording instead of a switch.
    private static final Map<String, BiConsumer<EntryBuilder, LockRef>> LOCK_LINES = Map.of(
            "locked", EntryBuilder::locked,
            "waiting to lock", EntryBuilder::blockedOn,
            "waiting on", EntryBuilder::releasedInWait,
            "waiting to re-lock in wait()", EntryBuilder::relocking,
            "parking to wait for", EntryBuilder::blockedOn);

    private static final Pattern CPU = Pattern.compile("\\bcpu=([0-9.]+)ms\\b");

    private final List<ThreadEntry> threads = new ArrayList<>();
    private final List<Set<String>> reportedDeadlocks = new ArrayList<>();
    private Section section = Section.THREADS;
    private EntryBuilder current; // null before the first thread header
    private int unknownLines;

    private DumpParser() {}

    static ThreadDumpReport parse(Stream<String> lines) {
        var parser = new DumpParser();
        lines.forEach(parser::accept);
        parser.finishThread();
        return new ThreadDumpReport(parser.threads, parser.unknownLines, parser.reportedDeadlocks);
    }

    private void accept(String line) {
        boolean applied = Stream.concat(ANYWHERE.stream(), RULES.get(section).stream())
                .map(rule -> apply(rule, line))
                .filter(Optional::isPresent)
                .findFirst()
                .map(Optional::get)
                .orElse(false);
        if (!applied) {
            unknownLines++;
        }
    }

    // Empty when the pattern does not match; otherwise whether the action could use the line.
    private Optional<Boolean> apply(Rule rule, String line) {
        Matcher match = rule.pattern().matcher(line);
        return match.matches() ? Optional.of(rule.action().test(this, match)) : Optional.empty();
    }

    private boolean startThread(Matcher match) {
        finishThread();
        current = new EntryBuilder(match.group(1), javaId(match.group(2)), nid(match.group(3)), cpu(match.group()));
        return true;
    }

    private boolean state(Matcher match) {
        return current != null && current.state(Thread.State.valueOf(match.group(1)));
    }

    private boolean frame(Matcher match) {
        return current != null && current.frame(Frame.parse(match.group(1)));
    }

    private boolean lockLine(Matcher match) {
        if (current == null) {
            return false;
        }
        LOCK_LINES.get(match.group(1)).accept(current, new LockRef(match.group(2), match.group(3)));
        return true;
    }

    private boolean ownedSynchronizer(Matcher match) {
        return current != null && current.owns(new LockRef(match.group(1), match.group(2)));
    }

    private boolean startCycle(Matcher match) {
        finishThread();
        reportedDeadlocks.add(new TreeSet<>());
        section = Section.DEADLOCK_SUMMARY;
        return true;
    }

    private boolean cycleMember(Matcher match) {
        return reportedDeadlocks.getLast().add(match.group(1));
    }

    private boolean startCycleStacks(Matcher match) {
        section = Section.DEADLOCK_STACKS;
        return true;
    }

    private void finishThread() {
        if (current != null) {
            threads.add(current.build());
            current = null;
        }
    }

    private static OptionalLong javaId(String id) {
        return id == null ? OptionalLong.empty() : OptionalLong.of(Long.parseLong(id));
    }

    // Decimal since JDK 18, hexadecimal ("nid=0x1a2b") before.
    private static long nid(String nid) {
        return nid.startsWith("0x") ? Long.parseLong(nid.substring(2), 16) : Long.parseLong(nid);
    }

    private static OptionalDouble cpu(String header) {
        Matcher match = CPU.matcher(header);
        return match.find() ? OptionalDouble.of(Double.parseDouble(match.group(1))) : OptionalDouble.empty();
    }

    // Collects one thread's lines. A monitor the thread released inside Object.wait() still shows a "- locked" line
    // further down its stack (the frame did enter it), so build() drops it from what the thread holds.
    private static final class EntryBuilder {

        private final String name;
        private final OptionalLong javaId;
        private final long nid;
        private final OptionalDouble cpuMillis;
        private final List<Frame> frames = new ArrayList<>();
        private final Set<LockRef> locked = new LinkedHashSet<>();
        private final Set<String> released = new LinkedHashSet<>();
        private final Set<LockRef> owned = new LinkedHashSet<>();
        private Thread.State state;
        private LockRef blockedOn;

        EntryBuilder(String name, OptionalLong javaId, long nid, OptionalDouble cpuMillis) {
            this.name = name;
            this.javaId = javaId;
            this.nid = nid;
            this.cpuMillis = cpuMillis;
        }

        boolean state(Thread.State value) {
            state = value;
            return true;
        }

        boolean frame(Frame frame) {
            frames.add(frame);
            return true;
        }

        void locked(LockRef lock) {
            locked.add(lock);
        }

        void blockedOn(LockRef lock) {
            blockedOn = lock;
        }

        void releasedInWait(LockRef lock) {
            released.add(lock.address());
        }

        void relocking(LockRef lock) {
            releasedInWait(lock);
            blockedOn(lock);
        }

        boolean owns(LockRef synchronizer) {
            owned.add(synchronizer);
            return true;
        }

        ThreadEntry build() {
            List<LockRef> held = Stream.concat(
                            locked.stream().filter(lock -> !released.contains(lock.address())), owned.stream())
                    .toList();
            return new ThreadEntry(
                    name,
                    javaId,
                    nid,
                    cpuMillis,
                    Optional.ofNullable(state),
                    frames,
                    held,
                    Optional.ofNullable(blockedOn));
        }
    }
}
