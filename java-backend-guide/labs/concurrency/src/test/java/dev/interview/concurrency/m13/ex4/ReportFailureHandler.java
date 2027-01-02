package dev.interview.concurrency.m13.ex4;

import java.lang.reflect.Method;
import java.util.Objects;
import org.slf4j.MDC;
import org.springframework.aop.interceptor.AsyncUncaughtExceptionHandler;
import org.springframework.scheduling.annotation.AsyncConfigurer;

// The home for exceptions of void @Async methods (Ex13.4). As an AsyncConfigurer it replaces Spring's default
// handler, which only logs. Spring calls it inside the task, on the reports thread, while the decorator's context is
// still installed, so the request ID is there to read. It records identifiers, never the arguments (params).
public final class ReportFailureHandler implements AsyncConfigurer, AsyncUncaughtExceptionHandler {

    private final ReportFailures failures;

    public ReportFailureHandler(ReportFailures failures) {
        this.failures = Objects.requireNonNull(failures, "failures");
    }

    @Override
    public AsyncUncaughtExceptionHandler getAsyncUncaughtExceptionHandler() {
        return this;
    }

    @Override
    public void handleUncaughtException(Throwable failure, Method method, Object... params) {
        failures.record(new ReportFailure(
                method.getName(),
                MDC.get(RequestContext.MDC_KEY),
                Thread.currentThread().getName(),
                failure));
    }
}
