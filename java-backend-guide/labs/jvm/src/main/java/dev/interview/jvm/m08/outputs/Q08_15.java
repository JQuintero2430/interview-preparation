package dev.interview.jvm.m08.outputs;

import java.io.File;
import java.nio.file.Path;
import java.security.CodeSource;
import java.util.Arrays;
import java.util.List;

// Q08.15 probe, started by the test with different -cp, CLASSPATH and wildcard settings: prints the class path the
// launcher gave the JVM (entry file names only) and, for each class name in its arguments, the entry it came from.
public final class Q08_15 {

    private Q08_15() {}

    public static void main(String[] classNames) {
        List<String> entries = Arrays.stream(
                        System.getProperty("java.class.path").split(File.pathSeparator))
                .map(entry -> Path.of(entry).getFileName().toString())
                .toList();
        System.out.println("class path: " + entries);
        for (String name : classNames) {
            System.out.println(name + ": " + whereFrom(name));
        }
    }

    private static String whereFrom(String name) {
        try {
            CodeSource source = Class.forName(name).getProtectionDomain().getCodeSource();
            return "found in " + Path.of(source.getLocation().toURI()).getFileName();
        } catch (ClassNotFoundException e) {
            return "not found";
        } catch (java.net.URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }
}
