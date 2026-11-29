package dev.interview.javalanguage.m07.s06;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;

// The same report as src/test/resources/m07/s06/ExtensionReport.java, with one single-type import per type.
public final class LegacyExtensionReport {

    private LegacyExtensionReport() {}

    public static Map<String, Long> countByExtension(List<Path> files) {
        return files.stream()
                .map(LegacyExtensionReport::extension)
                .collect(Collectors.groupingBy(Function.identity(), TreeMap::new, Collectors.counting()));
    }

    private static String extension(Path file) {
        String name = file.getFileName().toString();
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1);
    }
}
