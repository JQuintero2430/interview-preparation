package dev.interview.concurrency.m12.ex3;

// Exercise 12.3: a load failed. The caller that ran the loader and every caller that waited for that same load get
// one of these, with the loader's exception as the cause. Nothing was cached, so the next call loads again.
public final class LoadException extends Exception {

    private final transient Object key;

    LoadException(Object key, Throwable cause) {
        super("loading " + key + " failed: " + cause, cause);
        this.key = key;
    }

    public Object key() {
        return key;
    }
}
