package dev.interview.jvm.m09.s04;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;

// Run in a child JVM by CollectorSelectionTest: prints the collector it runs, then each MXBean name.
public final class SelectionProbe {

    private SelectionProbe() {}

    public static void main(String[] args) {
        System.out.println("running: " + RunningCollector.current());
        for (GarbageCollectorMXBean bean : ManagementFactory.getGarbageCollectorMXBeans()) {
            System.out.println("bean: " + bean.getName());
        }
    }
}
