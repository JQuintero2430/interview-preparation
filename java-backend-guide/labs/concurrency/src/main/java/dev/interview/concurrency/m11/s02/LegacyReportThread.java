package dev.interview.concurrency.m11.s02;

import java.util.concurrent.atomic.AtomicReference;

// Legacy style: the task is written inside a Thread subclass. The task cannot be handed to an executor, a
// virtual thread or a test without its thread, and the class can extend nothing else (M11 §2).
public final class LegacyReportThread extends Thread {

    private final AtomicReference<String> ranOn = new AtomicReference<>();

    public LegacyReportThread(String name) {
        super(name);
    }

    @Override
    public void run() {
        ranOn.set(Thread.currentThread().getName());
    }

    public String ranOn() {
        return ranOn.get();
    }
}
