package dev.interview.concurrency.m13.ex4;

import dev.interview.concurrency.m13.s11.CapturedContext;
import dev.interview.concurrency.m13.s11.ContextSlot;
import java.util.List;
import org.springframework.core.task.TaskDecorator;

// Carries the MDC and the RequestContext from the submitting thread to the reports thread (Ex13.4). decorate runs
// inside ThreadPoolTaskExecutor's execute, on the caller, so the capture sees the request's context; the wrapper
// installs it on the worker and, in finally, puts back what the worker had (on a pool thread: nothing).
public final class RequestContextTaskDecorator implements TaskDecorator {

    private static final List<ContextSlot<?>> SLOTS = List.of(MdcSlot.INSTANCE, CurrentRequest.SLOT);

    @Override
    public Runnable decorate(Runnable task) {
        return CapturedContext.capture(SLOTS).wrap(task);
    }
}
