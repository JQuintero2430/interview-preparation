package dev.interview.jvm.m09.s05;

import com.sun.management.HotSpotDiagnosticMXBean;
import java.lang.management.ManagementFactory;

// G1's region arithmetic as HotSpot 25 computes it (g1HeapRegion.cpp, g1HeapRegionBounds.hpp, g1CollectedHeap.hpp).
// A model of the rules, checked against real JVMs by G1RegionsTest; it allocates nothing.
public final class G1Regions {

    private static final long MB = 1024 * 1024;
    private static final long MIN_REGION = MB;
    private static final long MAX_ERGONOMIC_REGION = 32 * MB;
    private static final long MAX_REGION = 512 * MB;
    private static final long TARGET_REGION_COUNT = 2048;

    private G1Regions() {}

    // No -XX:G1HeapRegionSize: aim at about 2048 regions, between 1 MB and 32 MB, rounded up to a power of two.
    public static long ergonomicRegionSize(long maxHeapBytes) {
        return roundUpToPowerOfTwo(Math.clamp(maxHeapBytes / TARGET_REGION_COUNT, MIN_REGION, MAX_ERGONOMIC_REGION));
    }

    // -XX:G1HeapRegionSize=n: rounded up to a power of two, then kept between 1 MB and 512 MB.
    public static long requestedRegionSize(long requestedBytes) {
        return Math.clamp(roundUpToPowerOfTwo(requestedBytes), MIN_REGION, MAX_REGION);
    }

    // Strictly more than half a region: TLABs are capped at half a region, so an object of exactly that size is not.
    public static boolean isHumongous(long objectBytes, long regionBytes) {
        return objectBytes > regionBytes / 2;
    }

    // A humongous object takes whole contiguous regions.
    public static long regionsFor(long objectBytes, long regionBytes) {
        return Math.ceilDiv(objectBytes, regionBytes);
    }

    // The tail of the last region, unusable by anything else until the object dies.
    public static long wastedBytes(long objectBytes, long regionBytes) {
        return regionsFor(objectBytes, regionBytes) * regionBytes - objectBytes;
    }

    // The region size of this JVM; 0 when it does not run G1.
    public static long currentRegionSize() {
        var diagnostics = ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class);
        return Long.parseLong(diagnostics.getVMOption("G1HeapRegionSize").getValue());
    }

    private static long roundUpToPowerOfTwo(long value) {
        long highest = Long.highestOneBit(value);
        return highest == value ? value : highest << 1;
    }
}
