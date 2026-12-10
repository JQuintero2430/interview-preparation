package dev.interview.jvm.m09.s04;

import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;

// Run in a child JVM by ClassUnloadingTest: loads UnloadablePlugin through a throw-away loader, drops the loader,
// then requests collections until the Class object is gone or the request budget (args[0]) is spent.
public final class UnloadProbe {

    private static final long STEP_MILLIS = 20;

    private UnloadProbe() {}

    public static void main(String[] args) throws Exception {
        int maxRequests = Integer.parseInt(args[0]);
        ReferenceQueue<Class<?>> cleared = new ReferenceQueue<>();
        WeakReference<Class<?>> plugin = loadInThrowAwayLoader(cleared);

        int requests = 0;
        while (requests < maxRequests && !plugin.refersTo(null)) {
            System.gc(); // a request: G1 with ExplicitGCInvokesConcurrent only starts a concurrent cycle
            requests++;
            // Waits for the condition itself (the reference enqueued once the class is gone), bounded per request.
            if (cleared.remove(STEP_MILLIS) != null) {
                break;
            }
        }
        System.out.println("unloaded=" + plugin.refersTo(null));
    }

    // A separate method, so no local variable of main keeps the loader or the class reachable.
    private static WeakReference<Class<?>> loadInThrowAwayLoader(ReferenceQueue<Class<?>> cleared)
            throws Exception {
        URL classes = Path.of(UnloadProbe.class
                        .getProtectionDomain()
                        .getCodeSource()
                        .getLocation()
                        .toURI())
                .toUri()
                .toURL();
        try (var loader = new URLClassLoader(new URL[] {classes}, null)) {
            Class<?> plugin = loader.loadClass(UnloadablePlugin.class.getName());
            plugin.getDeclaredFields(); // link it, as real use would
            return new WeakReference<>(plugin, cleared);
        }
    }
}
