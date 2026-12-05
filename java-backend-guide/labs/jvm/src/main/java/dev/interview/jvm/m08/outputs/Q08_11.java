package dev.interview.jvm.m08.outputs;

// Q08.11: which of these actions initializes Config? Run in a fresh JVM, so nothing is initialized beforehand.
public final class Q08_11 {

    static class Config {
        static final int MAX_ITEMS = 50; // a constant variable
        static int requests;

        static {
            System.out.println("Config initialized");
        }

        static int limit() {
            return MAX_ITEMS;
        }
    }

    static class SubConfig extends Config {
        static {
            System.out.println("SubConfig initialized");
        }
    }

    private Q08_11() {}

    public static void main(String[] args) throws ClassNotFoundException {
        System.out.println("1 constant: " + Config.MAX_ITEMS);
        Config[] slots = new Config[3];
        System.out.println("2 array: " + slots.length);
        Class<?> literal = Config.class;
        System.out.println("3 class literal: " + literal.getSimpleName());
        Class<?> found = Class.forName(Config.class.getName(), false, Q08_11.class.getClassLoader());
        System.out.println("4 forName(false): " + found.getSimpleName());
        System.out.println("5 inherited field: " + SubConfig.requests);
        System.out.println("6 static method: " + Config.limit());
    }
}
