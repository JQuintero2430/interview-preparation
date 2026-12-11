package dev.interview.jvm.m10.s02;

// Child-JVM main for §2's devirtualization test. total() has one interface call site, shape.area().
// "1", "2" and "3" fill the array with that many shape classes in equal shares before any call, so the type
// profile of the call site is monomorphic, bimorphic or megamorphic from the start. "switch" runs with circles only
// until total() is compiled by C2, then with all three classes. All three classes are loaded in every mode, so
// class hierarchy analysis cannot prove a single target and C2 must rely on the profile.
public final class CallSiteProbe {

    private static final int SHAPES = 60;
    private static final int ROUNDS = 20_000;
    // After the switch, run long enough for C2 to finish recompiling total() before the JVM exits.
    private static final int ROUNDS_AFTER_SWITCH = 100_000;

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

    public static void main(String[] args) {
        Shape[] mixed = shapes(3);
        double sum;
        if (args[0].equals("switch")) {
            sum = run(shapes(1), ROUNDS);
            System.out.println("three classes from now on");
            sum += run(mixed, ROUNDS_AFTER_SWITCH);
        } else {
            sum = run(shapes(Integer.parseInt(args[0])), ROUNDS);
        }
        System.out.println("result " + sum + " " + mixed.length);
    }
}
