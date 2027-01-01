package dev.interview.concurrency.m13.ex2;

// What a ProductPageService reports while it builds a page (Ex13.2): every stage it runs, with the thread that ran
// it, and every optional part served from a fallback. Production binds it to traces and metrics; the tests record it.
public interface PageObserver {

    PageObserver NONE = new PageObserver() {};

    default void stageRan(String stage, Thread thread) {}

    default void degraded(String productId, Degradation degradation) {}
}
