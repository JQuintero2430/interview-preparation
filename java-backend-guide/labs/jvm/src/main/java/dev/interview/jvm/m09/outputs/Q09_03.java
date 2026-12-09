package dev.interview.jvm.m09.outputs;

import dev.interview.jvm.m09.s01.Node;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntSupplier;

// Q09.03: four objects created by one method; after it returns, which can the collector reclaim?
public final class Q09_03 {

    static final Map<String, byte[]> REPORT_CACHE = new HashMap<>();
    static final List<Runnable> LISTENERS = new ArrayList<>();

    static final class Screen {
        private final byte[] pixels = new byte[1024];

        void open() {
            LISTENERS.add(() -> repaint()); // the lambda calls an instance method, so it captures this Screen
        }

        void repaint() {
            pixels[0]++;
        }
    }

    static Map<String, WeakReference<Object>> buildPage() {
        Node first = new Node("first");
        Node second = new Node("second");
        first.linkTo(second);
        second.linkTo(first);

        Screen screen = new Screen();
        screen.open();

        byte[] entry = new byte[1024];
        REPORT_CACHE.put("report-1", entry);

        byte[] draft = new byte[1024];
        IntSupplier draftSize = () -> draft.length; // captures the local draft
        draftSize.getAsInt();

        Map<String, WeakReference<Object>> watched = new LinkedHashMap<>();
        watched.put("cycle", new WeakReference<>(first));
        watched.put("screen", new WeakReference<>(screen));
        watched.put("cache entry", new WeakReference<>(entry));
        watched.put("captured local", new WeakReference<>(draft));
        return watched;
    }

    public static void main(String[] args) {
        Map<String, WeakReference<Object>> watched = buildPage();
        for (int i = 0; i < 10; i++) {
            System.gc(); // a request: the JVM may ignore it
        }
        watched.forEach((name, reference) ->
                System.out.println(name + ": " + (reference.refersTo(null) ? "collected" : "reachable")));
    }
}
