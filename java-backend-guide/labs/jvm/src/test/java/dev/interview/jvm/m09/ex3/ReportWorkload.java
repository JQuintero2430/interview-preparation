package dev.interview.jvm.m09.ex3;

import java.io.IOException;
import java.io.OutputStream;
import java.util.zip.CRC32;
import java.util.zip.CheckedOutputStream;

// Child-JVM main: serves the same export many times, the way a report endpoint would, and sends each result to a
// checksum instead of a socket. Arguments: "legacy" (ReportBuilder) or "chunked" (ChunkedReportBuilder sized from
// this JVM's region size), the number of rows, the number of requests.
public final class ReportWorkload {

    private ReportWorkload() {}

    public static void main(String[] args) throws IOException {
        boolean legacy = args[0].equals("legacy");
        var report = Report.sample(Integer.parseInt(args[1]));
        int requests = Integer.parseInt(args[2]);
        var legacyBuilder = new ReportBuilder();
        var chunkedBuilder = new ChunkedReportBuilder(ChunkSizing.fromRunningJvm());
        var checksum = new CheckedOutputStream(OutputStream.nullOutputStream(), new CRC32());
        for (int i = 0; i < requests; i++) {
            if (legacy) {
                checksum.write(legacyBuilder.build(report));
            } else {
                chunkedBuilder.build(report).writeTo(checksum);
            }
        }
        System.out.println(
                "requests=" + requests + " crc=" + checksum.getChecksum().getValue());
    }
}
