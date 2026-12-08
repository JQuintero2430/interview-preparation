package dev.interview.jvm.m09.s05;

// Child-JVM main: prints the region size G1Regions reads from the running JVM.
public final class RegionSizeProbe {

    private RegionSizeProbe() {}

    public static void main(String[] args) {
        System.out.println("region=" + G1Regions.currentRegionSize());
    }
}
