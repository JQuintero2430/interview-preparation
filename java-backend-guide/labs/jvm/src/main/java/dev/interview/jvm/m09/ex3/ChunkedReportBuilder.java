package dev.interview.jvm.m09.ex3;

import java.io.IOException;
import java.io.UncheckedIOException;

// The redesign: the same CSV, kept in chunks that each stay below half a G1 region.
public final class ChunkedReportBuilder {

    private final ChunkSizing sizing;

    public ChunkedReportBuilder(ChunkSizing sizing) {
        this.sizing = sizing;
    }

    public ChunkedBytes build(Report report) {
        var out = new ChunkedOutputStream(sizing);
        try {
            CsvReportWriter.write(report, out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toChunkedBytes();
    }
}
