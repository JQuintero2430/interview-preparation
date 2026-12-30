package dev.interview.concurrency.m13.s10;

import org.springframework.scheduling.annotation.Async;

// Under review: renderAll is meant to render every report in the background.
public class SelfCallingReports {

    private final ThreadLog log;

    public SelfCallingReports(ThreadLog log) {
        this.log = log;
    }

    public void renderAll() {
        render("daily");
    }

    @Async
    public void render(String reportId) {
        log.record();
    }

    @Async
    void renderPackagePrivate(String reportId) {
        log.record();
    }

    public void renderPrivateFromInside(String reportId) {
        renderPrivate(reportId);
    }

    @Async
    private void renderPrivate(String reportId) {
        log.record();
    }
}
