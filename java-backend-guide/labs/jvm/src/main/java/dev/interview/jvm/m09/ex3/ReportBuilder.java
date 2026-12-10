package dev.interview.jvm.m09.ex3;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;

// The given code: the whole report in one byte[] per request. ByteArrayOutputStream at least doubles its buffer when
// it is full, and toByteArray() copies the content into one more array of the exact size.
public class ReportBuilder {

    public byte[] build(Report report) {
        var buffer = new ByteArrayOutputStream();
        try {
            CsvReportWriter.write(report, buffer);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return buffer.toByteArray();
    }
}
