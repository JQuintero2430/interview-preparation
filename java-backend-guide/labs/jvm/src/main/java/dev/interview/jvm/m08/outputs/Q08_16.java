package dev.interview.jvm.m08.outputs;

import dev.interview.jvm.m08.s05.InMemoryClassLoader;
import java.io.IOException;
import java.io.InputStream;
import java.util.Map;

// Q08.16 (Output): the same class bytes defined by two loaders, compared with ==, isInstance, Class.cast and a cast
// in the source. Messages name classes in full and end with a loader's hash code, so the program shortens both.
public final class Q08_16 {

    public static class Widget {}

    private Q08_16() {}

    public static void main(String[] args) throws Exception {
        byte[] bytes = classFile(Widget.class);
        Map<String, byte[]> classFiles = Map.of(Widget.class.getName(), bytes);
        ClassLoader parent = ClassLoader.getPlatformClassLoader(); // cannot see the class path, so each loader defines
        Class<?> a = new InMemoryClassLoader("loader-a", classFiles, parent).loadClass(Widget.class.getName());
        Class<?> b = new InMemoryClassLoader("loader-b", classFiles, parent).loadClass(Widget.class.getName());
        Object widget = a.getDeclaredConstructor().newInstance();

        System.out.println("1 same name: " + a.getName().equals(b.getName()));
        System.out.println("2 a == b: " + (a == b));
        System.out.println("3 a == Widget.class: " + (a == Widget.class));
        System.out.println("4 a.isInstance(widget): " + a.isInstance(widget));
        System.out.println("5 b.isInstance(widget): " + b.isInstance(widget));
        try {
            b.cast(widget);
        } catch (ClassCastException e) {
            System.out.println("6 b.cast(widget): " + shorten(e.getMessage()));
        }
        try {
            Widget mine = (Widget) widget; // checkcast against the Widget of this class's own loader, 'app'
            System.out.println("7 unreachable " + mine);
        } catch (ClassCastException e) {
            System.out.println("7 (Widget) widget: " + shorten(e.getMessage()));
        }
    }

    private static byte[] classFile(Class<?> type) throws IOException {
        String file = type.getName().substring(type.getPackageName().length() + 1) + ".class";
        try (InputStream in = type.getResourceAsStream(file)) {
            return in.readAllBytes();
        }
    }

    private static String shorten(String message) {
        return message.replace(Widget.class.getName(), "Widget").replaceAll(" @[0-9a-f]+", "");
    }
}
