package dev.interview.jvm.m09.ex3;

import java.util.List;
import java.util.stream.LongStream;

// The rows of one export request.
public record Report(List<ReportRow> rows) {

    private static final String NOTE = "n".repeat(271);

    public Report {
        rows = List.copyOf(rows);
    }

    // Deterministic sample data: every line is 307 bytes, so 2,000 rows plus the header make 614,030 bytes (~600 KB).
    public static Report sample(int rowCount) {
        return new Report(LongStream.range(0, rowCount)
                .mapToObj(i -> new ReportRow(i, "customer-%05d".formatted(i % 100_000), i * 1_234 % 10_000_000, NOTE))
                .toList());
    }
}
