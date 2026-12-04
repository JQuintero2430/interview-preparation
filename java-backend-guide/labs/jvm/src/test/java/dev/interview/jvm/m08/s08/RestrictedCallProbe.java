package dev.interview.jvm.m08.s08;

import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.ValueLayout;
import java.util.Set;

// Child-JVM main for NativeAccessTest. Every call here comes from the unnamed module (the class path):
// "linker" creates two downcall handles, "loadLibrary" asks System.loadLibrary for a library that does not exist,
// "both" does the first then the second. The native-access flags under test are passed by the test to the child JVM.
public final class RestrictedCallProbe {

    private RestrictedCallProbe() {}

    public static void main(String[] args) {
        Set<String> steps = switch (args.length == 0 ? "linker" : args[0]) {
            case "loadLibrary" -> Set.of("loadLibrary");
            case "both" -> Set.of("linker", "loadLibrary");
            default -> Set.of("linker");
        };
        if (steps.contains("linker")) {
            createDowncallHandles();
        }
        if (steps.contains("loadLibrary")) {
            loadMissingLibrary();
        }
    }

    private static void createDowncallHandles() {
        Linker linker = Linker.nativeLinker();
        linker.downcallHandle(
                linker.defaultLookup().find("abs").orElseThrow(),
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));
        linker.downcallHandle(
                linker.defaultLookup().find("labs").orElseThrow(),
                FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG));
        System.out.println("two downcall handles created");
    }

    private static void loadMissingLibrary() {
        try {
            System.loadLibrary(JniChecksum.LIBRARY);
        } catch (UnsatisfiedLinkError e) {
            System.out.println("UnsatisfiedLinkError");
        }
    }
}
