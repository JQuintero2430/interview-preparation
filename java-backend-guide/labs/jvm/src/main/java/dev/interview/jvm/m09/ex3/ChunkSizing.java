package dev.interview.jvm.m09.ex3;

import dev.interview.jvm.m09.s05.G1Regions;

// How large the chunks of a ChunkedOutputStream may grow. The first chunk is small, each next one doubles, and none
// exceeds maxChunkLength: a quarter of the G1 region, far below the half-region threshold even with the array header.
public record ChunkSizing(int firstChunkLength, int maxChunkLength) {

    static final int FIRST_CHUNK_LENGTH = 8 * 1024;
    // A quarter of G1's smallest region (1 MB): never humongous, whatever region size G1 would pick.
    static final int WITHOUT_G1 = 256 * 1024;

    public ChunkSizing {
        if (firstChunkLength <= 0 || maxChunkLength < firstChunkLength) {
            throw new IllegalArgumentException(
                    "need 0 < first <= max, got " + firstChunkLength + ", " + maxChunkLength);
        }
    }

    // The region size this JVM reports; 0 means G1 is not running, so no region size applies.
    public static ChunkSizing fromRunningJvm() {
        return forRegion(G1Regions.currentRegionSize());
    }

    public static ChunkSizing forRegion(long regionBytes) {
        if (regionBytes <= 0) {
            return new ChunkSizing(FIRST_CHUNK_LENGTH, WITHOUT_G1);
        }
        int quarter = Math.toIntExact(regionBytes / 4);
        return new ChunkSizing(Math.min(FIRST_CHUNK_LENGTH, quarter), quarter);
    }

    int nextLength(int previousLength) {
        return (int) Math.min(2L * previousLength, maxChunkLength);
    }
}
