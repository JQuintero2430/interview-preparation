package dev.interview.jvm.m10.s02;

import java.lang.management.ManagementFactory;
import java.util.List;
import javax.management.JMException;
import javax.management.ObjectName;

// Child-JVM main for §2's devirtualization test. total() has one interface call site, shape.area().
// "1", "2" and "3" fill the array with that many shape classes in equal shares before any call, so the type
// profile of the call site is monomorphic, bimorphic or megamorphic from the start. "switch" runs with circles only
// until C2 code for total() is in use, then with all three classes until a new C2 compilation of total() is in use,
// so a loaded machine whose compile queue lags cannot end the run before the recompilation (both waits poll
// Compiler.codelist and give up after 60 s). All three classes are loaded in every mode, so class hierarchy analysis
// cannot prove a single target and C2 must rely on the profile.
public final class CallSiteProbe {

    private static final int SHAPES = 60;
    private static final int ROUNDS = 20_000;
    private static final int ROUNDS_PER_BATCH = 1_000;
    private static final long COMPILE_TIMEOUT_NANOS = 60_000_000_000L;
    private static final String TOTAL = CallSiteProbe.class.getName() + ".total(";

    private CallSiteProbe() {}

    interface Shape {
        double area();
    }

    record Circle(double radius) implements Shape {
        @Override
        public double area() {
            return 3.0 * radius * radius;
        }
    }

    record Square(double side) implements Shape {
        @Override
        public double area() {
            return side * side;
        }
    }

    record Triangle(double base, double height) implements Shape {
        @Override
        public double area() {
            return base * height / 2;
        }
    }

    static double total(Shape[] shapes) {
        double sum = 0;
        for (Shape shape : shapes) {
            sum += shape.area();
        }
        return sum;
    }

    static Shape[] shapes(int kinds) {
        Shape[] shapes = new Shape[SHAPES];
        for (int i = 0; i < SHAPES; i++) {
            shapes[i] = switch (i % kinds) {
                case 0 -> new Circle(i);
                case 1 -> new Square(i);
                default -> new Triangle(i, 2);
            };
        }
        return shapes;
    }

    static double run(Shape[] shapes, int rounds) {
        double sum = 0;
        for (int i = 0; i < rounds; i++) {
            sum += total(shapes);
        }
        return sum;
    }

    public static void main(String[] args) throws JMException {
        Shape[] mixed = shapes(3);
        double sum;
        if (args[0].equals("switch")) {
            sum = runUntilC2CodeInUse(shapes(1), List.of());
            List<String> before = c2CodeInUse(codeList());
            System.out.println("three classes from now on");
            sum += runUntilC2CodeInUse(mixed, before);
        } else {
            sum = run(shapes(Integer.parseInt(args[0])), ROUNDS);
        }
        System.out.println("result " + sum + " " + mixed.length);
    }

    // Runs batches of rounds until some C2 (tier 4) code for total() is in use whose compile id is not in `previous`.
    private static double runUntilC2CodeInUse(Shape[] shapes, List<String> previous) throws JMException {
        long deadline = System.nanoTime() + COMPILE_TIMEOUT_NANOS;
        double sum = 0;
        do {
            sum += run(shapes, ROUNDS_PER_BATCH);
            if (System.nanoTime() > deadline) {
                throw new IllegalStateException("no new C2 code for total() after 60 s:\n" + codeList());
            }
        } while (previous.containsAll(c2CodeInUse(codeList())));
        return sum;
    }

    // Compiler.codelist prints "<compile id> <tier> <state> <method> [...]", state 0 = in use. Returns the compile
    // ids of total()'s tier-4 code in use, or none while C1 (tier 1 to 3) code of total() is still in use: OSR code
    // is not marked, so only the retirement of the C1 standard entry shows that C2's standard entry is installed.
    static List<String> c2CodeInUse(String codeList) {
        List<String[]> inUse = codeList.lines()
                .map(line -> line.split(" "))
                .filter(fields -> fields.length > 3 && fields[2].equals("0") && fields[3].startsWith(TOTAL))
                .toList();
        if (inUse.stream().anyMatch(fields -> !fields[1].equals("4"))) {
            return List.of();
        }
        return inUse.stream().map(fields -> fields[0]).toList();
    }

    private static String codeList() throws JMException {
        return (String) ManagementFactory.getPlatformMBeanServer()
                .invoke(
                        new ObjectName("com.sun.management:type=DiagnosticCommand"),
                        "compilerCodelist",
                        new Object[] {null},
                        new String[] {String[].class.getName()});
    }
}
