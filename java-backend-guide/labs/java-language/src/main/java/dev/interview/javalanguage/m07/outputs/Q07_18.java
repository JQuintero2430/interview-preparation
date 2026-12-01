package dev.interview.javalanguage.m07.outputs;

// Module 07 Q07.18: prints which copy of shared.util.Version the JVM loaded, and from which module.
// Two JARs contain that class; the launch command decides which one wins, or whether the JVM starts at all.
public final class Q07_18 {

    private Q07_18() {}

    public static void main(String[] args) throws ReflectiveOperationException {
        Class<?> version = Class.forName("shared.util.Version");
        Module module = version.getModule();
        String origin = module.isNamed() ? "module " + module.getName() : "the unnamed module";
        System.out.println(version.getMethod("id").invoke(null) + " from " + origin);
    }
}
