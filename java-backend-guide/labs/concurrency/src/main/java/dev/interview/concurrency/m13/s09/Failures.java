package dev.interview.concurrency.m13.s09;

import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

// Finds the exception that actually happened (M13 §9). A failure that travelled through a dependent stage arrives
// wrapped in a CompletionException, and Future.get() wraps it in an ExecutionException; a handler that branches on
// the exception type must look through both wrappers first.
public final class Failures {

    private Failures() {}

    public static Throwable unwrap(Throwable failure) {
        Throwable current = failure;
        while (isWrapper(current) && current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }

    private static boolean isWrapper(Throwable failure) {
        return failure instanceof CompletionException || failure instanceof ExecutionException;
    }
}
