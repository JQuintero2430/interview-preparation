package dev.interview.jvm.m10.ex3;

import static java.util.Comparator.comparingLong;
import static java.util.stream.Collectors.toMap;

import dev.interview.jvm.m10.s05.ClassHistogramRow;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

// The difference between two class histograms of the same JVM (`jcmd <pid> GC.class_histogram` or `jmap -histo`),
// compared by class name: which classes gained instances between them, ranked by instance growth, then byte growth.
// Names are the key because objects move between collections, so two histograms can only be compared as aggregates.
// HotSpot prints one row per loaded class, so a name loaded by two class loaders has two rows: they are added up.
public final class HistogramDiff {

    // A class that grew: instances and bytes are the differences, after minus before.
    public record ClassGrowth(String className, String module, long instances, long bytes) {

        // HotSpot prints a module only for classes of a named module (the JDK's own, for a class-path application).
        // No module means the unnamed module: the application and the libraries on its class path.
        public boolean onClassPath() {
            return module.isEmpty();
        }
    }

    private static final Comparator<ClassGrowth> RANKING = comparingLong(ClassGrowth::instances)
            .thenComparingLong(ClassGrowth::bytes)
            .reversed();

    private final List<ClassGrowth> growth;

    private HistogramDiff(List<ClassGrowth> growth) {
        this.growth = growth;
    }

    // Lines that are not histogram rows (the pid line, the header, the separator, the "Total" line) are ignored.
    public static HistogramDiff parse(List<String> before, List<String> after) {
        Map<String, ClassGrowth> earlier = totals(before);
        List<ClassGrowth> grown = totals(after).values().stream()
                .map(later -> minus(later, earlier.get(later.className())))
                .filter(difference -> difference.instances() > 0)
                .sorted(RANKING)
                .toList();
        return new HistogramDiff(grown);
    }

    // Every class that gained instances, the most first.
    public List<ClassGrowth> growth() {
        return growth;
    }

    // The same ranking without the JDK's classes: where a leak in application code shows its own class names.
    public List<ClassGrowth> classPathGrowth() {
        return growth.stream().filter(ClassGrowth::onClassPath).toList();
    }

    private static Map<String, ClassGrowth> totals(List<String> histogram) {
        return ClassHistogramRow.parseAll(histogram).stream()
                .map(row -> new ClassGrowth(row.className(), row.module(), row.instances(), row.bytes()))
                .collect(toMap(ClassGrowth::className, total -> total, HistogramDiff::sum));
    }

    private static ClassGrowth sum(ClassGrowth first, ClassGrowth second) {
        return new ClassGrowth(
                first.className(),
                first.module(),
                first.instances() + second.instances(),
                first.bytes() + second.bytes());
    }

    private static ClassGrowth minus(ClassGrowth later, ClassGrowth earlier) {
        if (earlier == null) {
            return later;
        }
        return new ClassGrowth(
                later.className(),
                later.module(),
                later.instances() - earlier.instances(),
                later.bytes() - earlier.bytes());
    }
}
