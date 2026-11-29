package dev.interview.javalanguage.m07.s06;

import module java.base;

// One module import brings in Path (java.nio.file), List, Map and TreeMap (java.util),
// Function (java.util.function) and Collectors (java.util.stream).
public final class ExtensionReport {

    private ExtensionReport() {}

    public static Map<String, Long> countByExtension(List<Path> files) {
        return files.stream()
                .map(ExtensionReport::extension)
                .collect(Collectors.groupingBy(Function.identity(), TreeMap::new, Collectors.counting()));
    }

    private static String extension(Path file) {
        String name = file.getFileName().toString();
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1);
    }
}
