package dev.interview.jvm.m09.s04;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.List;

// Names the collector this JVM runs, from the names of its GarbageCollectorMXBeans (HotSpot names, JDK 25).
public enum RunningCollector {
    SERIAL("Copy", "MarkSweepCompact"),
    PARALLEL("PS Scavenge", "PS MarkSweep"),
    G1("G1 Young Generation", "G1 Old Generation"),
    ZGC("ZGC Minor Cycles", "ZGC Major Cycles"),
    SHENANDOAH("Shenandoah Cycles", "Shenandoah Pauses"),
    EPSILON("Epsilon Heap");

    private final List<String> beanNames;

    RunningCollector(String... beanNames) {
        this.beanNames = List.of(beanNames);
    }

    // Log this once at start-up: the JVM may have picked the collector, and the pick depends on the machine.
    public static RunningCollector current() {
        return fromBeanNames(ManagementFactory.getGarbageCollectorMXBeans().stream()
                .map(GarbageCollectorMXBean::getName)
                .toList());
    }

    public static RunningCollector fromBeanNames(List<String> names) {
        return Arrays.stream(values())
                .filter(collector -> names.containsAll(collector.beanNames))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("unknown collector beans: " + names));
    }
}
