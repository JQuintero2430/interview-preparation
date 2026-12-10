package dev.interview.jvm.m09.ex3;

import dev.interview.jvm.m09.s05.G1Regions;
import java.util.Collections;

// Child-JVM main: prints the region size this JVM reports, the chunk limit derived from it, and the largest chunk
// ChunkedReportBuilder allocates for a sample report. Argument: the number of rows.
public final class ChunkSizeProbe {

    private ChunkSizeProbe() {}

    public static void main(String[] args) {
        var sizing = ChunkSizing.fromRunningJvm();
        var bytes = new ChunkedReportBuilder(sizing).build(Report.sample(Integer.parseInt(args[0])));
        System.out.println("region=" + G1Regions.currentRegionSize());
        System.out.println("maxChunk=" + sizing.maxChunkLength());
        System.out.println("largestChunk=" + Collections.max(bytes.chunkCapacities()));
    }
}
