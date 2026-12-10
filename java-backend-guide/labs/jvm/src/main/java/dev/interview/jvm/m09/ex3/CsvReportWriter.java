package dev.interview.jvm.m09.ex3;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

// Renders a report as CSV into any OutputStream. Both builders use it, so their bytes can differ only in how they
// are buffered, never in what they contain.
public final class CsvReportWriter {

    private static final byte[] HEADER = "id,customer,amount_cents,note\n".getBytes(StandardCharsets.UTF_8);

    private CsvReportWriter() {}

    public static void write(Report report, OutputStream out) throws IOException {
        out.write(HEADER);
        for (ReportRow row : report.rows()) {
            out.write(row.toCsvLine().getBytes(StandardCharsets.UTF_8));
        }
    }
}
