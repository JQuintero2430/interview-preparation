package dev.interview.jvm.m08.outputs;

import dev.interview.jvm.m08.s05.InMemoryClassLoader;
import java.io.IOException;
import java.io.InputStream;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

// Q08.18 probe: "redeploys" an application many times, each time in a new class loader. With "leak", a host-owned
// list keeps one object of every deployment, so no loader can be collected; with "release", nothing does. Started
// by the test in a child JVM with a small -XX:MaxMetaspaceSize, so the leak ends in OutOfMemoryError quickly.
public final class Q08_18 {

    public static class Application {}

    private static final List<Object> HOST_LISTENERS = new ArrayList<>();

    private Q08_18() {}

    public static void main(String[] args) throws Exception {
        boolean leak = args[0].equals("leak");
        int redeploys = Integer.parseInt(args[1]);
        Map<String, byte[]> classFiles = Map.of(Application.class.getName(), classFile(Application.class));
        try {
            for (int i = 0; i < redeploys; i++) {
                Object listener = deploy(classFiles);
                if (leak) {
                    HOST_LISTENERS.add(listener);
                }
            }
            long unloaded = ManagementFactory.getClassLoadingMXBean().getUnloadedClassCount();
            System.out.println("completed " + redeploys + " redeploys, classes unloaded: " + (unloaded > 0));
        } catch (OutOfMemoryError e) {
            int deployed = HOST_LISTENERS.size();
            HOST_LISTENERS.clear(); // free the space before printing
            System.out.println("after " + (deployed > 1000 ? "more than 1000" : deployed) + " redeploys: " + e);
        }
    }

    private static Object deploy(Map<String, byte[]> classFiles) throws ReflectiveOperationException {
        ClassLoader loader = new InMemoryClassLoader("redeploy", classFiles, ClassLoader.getPlatformClassLoader());
        return loader.loadClass(Application.class.getName())
                .getDeclaredConstructor()
                .newInstance();
    }

    private static byte[] classFile(Class<?> type) throws IOException {
        String file = type.getName().substring(type.getPackageName().length() + 1) + ".class";
        try (InputStream in = type.getResourceAsStream(file)) {
            return in.readAllBytes();
        }
    }
}
