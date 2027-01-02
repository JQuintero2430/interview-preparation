package dev.interview.concurrency.m13.ex4;

import java.util.function.Supplier;
import org.slf4j.MDC;

// Test-side stand-in for the request filter: installs a request's MDC entry and RequestContext on the calling
// thread for the duration of the work, then removes both.
final class Requests {

    private Requests() {}

    static <T> T as(RequestContext request, Supplier<T> work) {
        MDC.put(RequestContext.MDC_KEY, request.requestId());
        CurrentRequest.set(request);
        try {
            return work.get();
        } finally {
            MDC.remove(RequestContext.MDC_KEY);
            CurrentRequest.clear();
        }
    }
}
