package dev.interview.jvm.m09.ex3;

import java.util.Locale;

// One line of the export. The fields are plain tokens (no commas, quotes or line breaks), so the CSV needs no quoting.
public record ReportRow(long id, String customer, long amountCents, String note) {

    String toCsvLine() {
        return String.format(Locale.ROOT, "%08d,%s,%010d,%s\n", id, customer, amountCents, note);
    }
}
