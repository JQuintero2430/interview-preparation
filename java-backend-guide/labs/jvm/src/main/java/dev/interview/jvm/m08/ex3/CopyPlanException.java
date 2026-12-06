package dev.interview.jvm.m08.ex3;

// The source and target types cannot be copied; thrown while the plan is built, before any object is created.
public final class CopyPlanException extends RuntimeException {

    public CopyPlanException(String message) {
        super(message);
    }
}
