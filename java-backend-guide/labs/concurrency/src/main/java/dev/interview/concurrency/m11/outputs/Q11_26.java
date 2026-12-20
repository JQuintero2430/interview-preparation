package dev.interview.concurrency.m11.outputs;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;

// Q11.26: a constructor lets "this" escape. The sensor replays its latest reading to every new listener inside
// addListener, on the caller's thread, so TemperatureAlarm.onReading runs before the constructor has assigned the
// final fields limit and unit, and reads their defaults (JLS §17.5.2). One thread, no race: the output is fixed.
public final class Q11_26 {

    private Q11_26() {}

    public static void main(String[] args) {
        Sensor sensor = new Sensor(75);
        TemperatureAlarm alarm = new TemperatureAlarm(sensor, 80, "celsius");
        System.out.println("after constructor: limit=" + alarm.limit + ", unit=" + alarm.unit);
        sensor.publish(85);
    }

    public static final class Sensor {

        private final List<IntConsumer> listeners = new ArrayList<>();
        private int latest;

        public Sensor(int initialReading) {
            latest = initialReading;
        }

        public void addListener(IntConsumer listener) {
            listeners.add(listener);
            listener.accept(latest); // replay at once, before addListener returns
        }

        public void publish(int reading) {
            latest = reading;
            listeners.forEach(listener -> listener.accept(reading));
        }
    }

    static final class TemperatureAlarm {

        private final int limit;
        private final String unit;

        TemperatureAlarm(Sensor sensor, int limit, String unit) {
            sensor.addListener(this::onReading); // "this" escapes: the sensor calls onReading right now
            this.limit = limit;
            this.unit = unit;
        }

        private void onReading(int reading) {
            System.out.println("onReading(" + reading + "): limit=" + limit + ", unit=" + unit);
        }
    }

    // Follow-up: a superclass constructor calls a method that a subclass overrides. The subclass's field initializers
    // have not run yet, so a field initialized with a computed value reads its default (null), while a field that is a
    // constant variable (final, initialized with a constant expression) is inlined by javac and reads its value.
    abstract static class Widget {

        private final String description;

        Widget() {
            description = describe(); // calls the subclass override before the subclass is initialized
        }

        abstract String describe();

        String description() {
            return description;
        }
    }

    static final class ComputedLabelWidget extends Widget {

        private final String label = String.valueOf("gauge"); // not a constant expression: assigned after super()

        @Override
        String describe() {
            return "label=" + label;
        }
    }

    static final class ConstantLabelWidget extends Widget {

        private final String label = "gauge"; // a constant variable: every read is compiled as the constant

        @Override
        String describe() {
            return "label=" + label;
        }
    }

    public static String computedLabelDescription() {
        return new ComputedLabelWidget().description();
    }

    public static String constantLabelDescription() {
        return new ConstantLabelWidget().description();
    }
}
