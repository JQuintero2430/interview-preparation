package dev.interview.jvm.m10.s03;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

// One line of -Xlog:class+load at info level, in the format of HotSpot 25 InstanceKlass::print_class_load_helper:
// "[<decorations>] <class name> source: <where the class came from>".
// Example: "[0.009s][info][class,load] java.lang.Object source: shared objects file"
public record ClassLoadLine(String className, String source) {

    private static final Pattern LINE = Pattern.compile("^(?:\\[[^\\]]*\\])*\\s*(\\S+) source: (.+)$");
    private static final String ARCHIVE = "shared objects file";
    private static final String TOP_LAYER = ARCHIVE + " (top)";

    // Where HotSpot took the class from, as the source field says.
    public enum Origin {
        // the static archive: the JDK's default CDS archive, a static archive or an AOT cache
        ARCHIVE,
        // the dynamic archive layered on top of the static one (-XX:ArchiveClassesAtExit)
        ARCHIVE_TOP_LAYER,
        // a class file read from a JAR on the class path
        JAR_FILE,
        // a class file read from a directory on the class path
        DIRECTORY,
        // a class file read from the JDK's run-time image (lib/modules)
        JDK_IMAGE,
        // a class defined at run time: lambda proxies, method-handle forms, hidden classes
        GENERATED
    }

    public static Optional<ClassLoadLine> parse(String line) {
        Matcher matcher = LINE.matcher(line);
        return matcher.matches()
                ? Optional.of(new ClassLoadLine(matcher.group(1), matcher.group(2)))
                : Optional.empty();
    }

    public static List<ClassLoadLine> parseAll(List<String> log) {
        return log.stream().map(ClassLoadLine::parse).flatMap(Optional::stream).toList();
    }

    // The first load of a class by its binary name ("pkg.Outer$Inner").
    public static Optional<ClassLoadLine> find(List<String> log, String className) {
        return parseAll(log).stream()
                .filter(line -> line.className().equals(className))
                .findFirst();
    }

    public static Map<Origin, Long> countByOrigin(List<String> log) {
        return parseAll(log).stream()
                .collect(Collectors.groupingBy(
                        ClassLoadLine::origin, () -> new EnumMap<>(Origin.class), Collectors.counting()));
    }

    public boolean fromArchive() {
        return origin() == Origin.ARCHIVE || origin() == Origin.ARCHIVE_TOP_LAYER;
    }

    public Origin origin() {
        return switch (source) {
            case TOP_LAYER -> Origin.ARCHIVE_TOP_LAYER;
            case ARCHIVE -> Origin.ARCHIVE;
            default -> fileOrigin(source);
        };
    }

    private static Origin fileOrigin(String source) {
        if (source.startsWith("jrt:/")) {
            return Origin.JDK_IMAGE;
        }
        if (source.startsWith("file:")) {
            return source.endsWith("/") ? Origin.DIRECTORY : Origin.JAR_FILE;
        }
        return Origin.GENERATED;
    }
}
