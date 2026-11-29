package dev.interview.javalanguage.m07.s07;

// Run in a child JVM with and without --limit-modules: prints whether java.sql is in the boot layer
// and whether a class of it can be loaded by name.
public final class ModuleGraphProbe {

    private ModuleGraphProbe() {}

    public static void main(String[] args) {
        System.out.println("java.sql in boot layer: "
                + ModuleLayer.boot().findModule("java.sql").isPresent());
        try {
            Class.forName("java.sql.Connection");
            System.out.println("loaded java.sql.Connection");
        } catch (ClassNotFoundException e) {
            System.out.println("ClassNotFoundException: " + e.getMessage());
        }
    }
}
