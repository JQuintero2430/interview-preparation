package dev.interview.concurrency.m13.ex4;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import org.slf4j.MDC;
import org.springframework.scheduling.annotation.Async;

// The slow report work, run on the reports pool (Ex13.4). Both @Async methods name their executor, so they never
// depend on which executor Spring or Boot would pick by default (M13 §10).
public class ReportService {

    private final ReportSource source;

    public ReportService(ReportSource source) {
        this.source = Objects.requireNonNull(source, "source");
    }

    @Async(ReportsAsyncConfiguration.REPORTS_EXECUTOR)
    public CompletableFuture<Report> render(String reportId) {
        String body = source.load(reportId);
        return CompletableFuture.completedFuture(stamped(reportId, body));
    }

    // void: no caller receives a failure, so it goes to the AsyncUncaughtExceptionHandler.
    @Async(ReportsAsyncConfiguration.REPORTS_EXECUTOR)
    public void refresh(String reportId) {
        source.refresh(reportId);
    }

    // Self-invocation: this call reaches render on "this", not on the proxy, so it runs on the caller's thread.
    // It is here as the contrast of criterion 5; the fix is to call render through the injected bean.
    public CompletableFuture<Report> renderDaily() {
        return render("daily");
    }

    private static Report stamped(String reportId, String body) {
        RequestContext request = CurrentRequest.get();
        return new Report(
                reportId,
                body,
                Thread.currentThread().getName(),
                MDC.get(RequestContext.MDC_KEY),
                request == null ? null : request.userId());
    }
}
