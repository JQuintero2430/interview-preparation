package dev.interview.concurrency.m13.ex4;

// Where report data comes from: a slow, blocking dependency (a database query, a remote service).
public interface ReportSource {

    String load(String reportId);

    void refresh(String reportId);
}
