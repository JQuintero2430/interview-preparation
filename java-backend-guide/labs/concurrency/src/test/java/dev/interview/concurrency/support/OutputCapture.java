package dev.interview.concurrency.support;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

// Copy of jvm support.OutputCapture, itself a copy of java-language m01.support.OutputCapture (labs stay independent
// Maven modules,
// SYLLABUS §9 decision 23).
// Captures what an action prints to System.out (STYLE-GUIDE §7.4). Not thread-safe: capture tests never run in
// parallel.
public final class OutputCapture {

    private OutputCapture() {}

    public static List<String> linesOf(Runnable action) {
        PrintStream original = System.out;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        System.setOut(new PrintStream(captured, true, StandardCharsets.UTF_8));
        try {
            action.run();
        } finally {
            System.setOut(original);
        }
        return captured.toString(StandardCharsets.UTF_8).lines().toList();
    }
}
