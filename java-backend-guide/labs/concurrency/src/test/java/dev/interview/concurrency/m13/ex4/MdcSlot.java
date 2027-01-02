package dev.interview.concurrency.m13.ex4;

import dev.interview.concurrency.m13.s11.ContextSlot;
import java.util.Map;
import org.slf4j.MDC;

// The whole SLF4J MDC as one context slot: get returns a copy (or null), set(null) clears (M13 §11).
enum MdcSlot implements ContextSlot<Map<String, String>> {
    INSTANCE;

    @Override
    public Map<String, String> get() {
        return MDC.getCopyOfContextMap();
    }

    @Override
    public void set(Map<String, String> value) {
        if (value == null) {
            MDC.clear();
            return;
        }
        MDC.setContextMap(value);
    }
}
