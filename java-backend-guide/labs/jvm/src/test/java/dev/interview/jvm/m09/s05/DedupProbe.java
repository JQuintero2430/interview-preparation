package dev.interview.jvm.m09.s05;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

// Child-JVM main (needs --add-opens java.base/java.lang=ALL-UNNAMED to read String.value): keeps Strings with equal
// content but separate backing arrays alive through collections, and reports whether two of them came to share one
// array. Deduplication runs on a background thread after a String reaches the age threshold, so the probe keeps
// requesting collections and allocating until the arrays are shared or a bounded number of rounds has passed.
public final class DedupProbe {

    private static final int STRINGS = 50_000;
    private static final int MAX_ROUNDS = 500;
    private static volatile Object sink;

    private DedupProbe() {}

    public static void main(String[] args) throws ReflectiveOperationException {
        List<String> kept = new ArrayList<>(STRINGS);
        for (int i = 0; i < STRINGS; i++) {
            kept.add(new String(("status-ACTIVE-" + (i % 10)).toCharArray()));
        }
        Field value = String.class.getDeclaredField("value");
        value.setAccessible(true);
        String first = kept.get(0);
        String twin = kept.get(10);
        System.out.println("shared before: " + (value.get(first) == value.get(twin)));
        int rounds = 0;
        while (value.get(first) != value.get(twin) && rounds < MAX_ROUNDS) {
            System.gc();
            churn();
            rounds++;
        }
        System.out.println("shared after: " + (value.get(first) == value.get(twin)));
        System.out.println("kept=" + kept.size());
    }

    private static void churn() {
        for (int i = 0; i < 1_000; i++) {
            sink = new byte[1_000];
        }
    }
}
