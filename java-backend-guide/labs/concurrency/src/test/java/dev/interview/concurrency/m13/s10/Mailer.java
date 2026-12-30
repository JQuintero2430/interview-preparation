package dev.interview.concurrency.m13.s10;

import org.springframework.scheduling.annotation.Async;

// One bean, two executors: the qualifier on @Async picks one by bean name; the plain @Async uses the default lookup.
public class Mailer {

    private final ThreadLog log;

    public Mailer(ThreadLog log) {
        this.log = log;
    }

    @Async("mailExecutor")
    public void send(String to) {
        log.record();
    }

    @Async
    public void sendWithDefault(String to) {
        log.record();
    }
}
