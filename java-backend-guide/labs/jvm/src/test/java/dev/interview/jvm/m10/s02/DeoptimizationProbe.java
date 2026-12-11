package dev.interview.jvm.m10.s02;

import java.nio.file.Path;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordingFile;

// Child-JVM main for §2's deoptimization tests.
// "branch": classify() runs 200,000 times with non-negative input, then once with a negative one.
// "subclass": checkout() runs 200,000 times with the only loaded Discount class, then a subclass is loaded.
// "jfr <file>": "branch" inside a JFR recording of jdk.Deoptimization events, which it prints back.
public final class DeoptimizationProbe {

    private static final int CALLS = 200_000;

    private DeoptimizationProbe() {}

    static class Discount {
        int apply(int price) {
            return price - price / 10;
        }
    }

    static class HolidayDiscount extends Discount {
        @Override
        int apply(int price) {
            return price / 2;
        }
    }

    static int classify(int amount) {
        if (amount < 0) {
            return refund(amount);
        }
        return amount + 1;
    }

    static int refund(int amount) {
        return -amount * 3;
    }

    static int checkout(Discount discount, int price) {
        return discount.apply(price) + 1;
    }

    static long branch() {
        long sum = 0;
        for (int i = 0; i < CALLS; i++) {
            sum += classify(i);
        }
        System.out.println("taking the rare branch");
        sum += classify(-5);
        for (int i = 0; i < CALLS; i++) {
            sum += classify(i);
        }
        return sum;
    }

    static long subclass() throws ClassNotFoundException {
        Discount discount = new Discount();
        long sum = 0;
        for (int i = 0; i < CALLS; i++) {
            sum += checkout(discount, i);
        }
        System.out.println("loading a subclass");
        Class.forName(HolidayDiscount.class.getName());
        return sum;
    }

    static long recorded(Path file) throws Exception {
        long sum;
        try (Recording recording = new Recording()) {
            recording.enable("jdk.Deoptimization");
            recording.start();
            sum = branch();
            recording.stop();
            recording.dump(file);
        }
        for (RecordedEvent event : RecordingFile.readAllEvents(file)) {
            System.out.println("event " + event.getString("method.name") + " " + event.getString("reason") + " "
                    + event.getString("action") + " " + event.getString("instruction") + " "
                    + event.getString("compiler"));
        }
        return sum;
    }

    public static void main(String[] args) throws Exception {
        long sum = switch (args[0]) {
            case "branch" -> branch();
            case "subclass" -> subclass();
            default -> recorded(Path.of(args[1]));
        };
        System.out.println("result " + sum);
    }
}
