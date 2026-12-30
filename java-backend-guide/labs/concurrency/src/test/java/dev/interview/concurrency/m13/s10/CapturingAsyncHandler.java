package dev.interview.concurrency.m13.s10;

import java.lang.reflect.Method;
import org.springframework.aop.interceptor.AsyncUncaughtExceptionHandler;
import org.springframework.scheduling.annotation.AsyncConfigurer;

// An AsyncConfigurer that only replaces the handler for exceptions thrown by void @Async methods.
public class CapturingAsyncHandler implements AsyncConfigurer, AsyncUncaughtExceptionHandler {

    private final CapturedFailures failures;

    public CapturingAsyncHandler(CapturedFailures failures) {
        this.failures = failures;
    }

    @Override
    public AsyncUncaughtExceptionHandler getAsyncUncaughtExceptionHandler() {
        return this;
    }

    @Override
    public void handleUncaughtException(Throwable ex, Method method, Object... params) {
        failures.record(method.getName() + " on " + Thread.currentThread().getName() + ": " + ex.getMessage());
    }
}
