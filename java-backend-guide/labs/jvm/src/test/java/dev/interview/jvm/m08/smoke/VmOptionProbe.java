package dev.interview.jvm.m08.smoke;

import com.sun.management.HotSpotDiagnosticMXBean;
import java.lang.management.ManagementFactory;

// Run in a child JVM by M08LabSmokeTest: prints the value of each HotSpot option named in the arguments.
public final class VmOptionProbe {

    private VmOptionProbe() {}

    public static void main(String[] args) {
        HotSpotDiagnosticMXBean hotSpot = ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class);
        for (String name : args) {
            System.out.println(name + "=" + hotSpot.getVMOption(name).getValue());
        }
    }
}
