package dev.interview.concurrency.m13.s11;

import java.util.Map;
import org.slf4j.MDC;
import org.springframework.core.task.TaskDecorator;

public class MdcTaskDecorator implements TaskDecorator {

    // Spring calls decorate inside execute, on the submitting thread: this copy is the caller's MDC.
    @Override
    public Runnable decorate(Runnable task) {
        Map<String, String> callerMdc = MDC.getCopyOfContextMap();
        return () -> {
            Map<String, String> workerMdc = MDC.getCopyOfContextMap();
            install(callerMdc);
            try {
                task.run();
            } finally {
                install(workerMdc);
            }
        };
    }

    private static void install(Map<String, String> mdc) {
        if (mdc == null) {
            MDC.clear();
            return;
        }
        MDC.setContextMap(mdc);
    }
}
