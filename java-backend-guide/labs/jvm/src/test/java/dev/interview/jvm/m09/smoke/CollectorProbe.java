package dev.interview.jvm.m09.smoke;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;

// Run in a child JVM by M09LabSmokeTest: prints the name of each garbage collector MXBean, one per line.
public final class CollectorProbe {

    private CollectorProbe() {}

    public static void main(String[] args) {
        for (GarbageCollectorMXBean collector : ManagementFactory.getGarbageCollectorMXBeans()) {
            System.out.println("collector: " + collector.getName());
        }
    }
}
