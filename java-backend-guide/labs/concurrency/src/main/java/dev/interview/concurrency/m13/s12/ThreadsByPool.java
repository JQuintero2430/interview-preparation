package dev.interview.concurrency.m13.s12;

import java.lang.management.ThreadInfo;
import java.util.Arrays;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

// Groups a thread dump the way M13 §12 reads one: by pool (the thread name without its "-N" suffix), state and the
// first frame that is not parking machinery. Fifty threads with the same key are one problem, not fifty.
public final class ThreadsByPool {

    private static final String[] PARKING_PACKAGES = {"jdk.internal.misc.", "java.util.concurrent.locks."};

    private ThreadsByPool() {}

    public static Map<String, Long> group(ThreadInfo[] threads) {
        return Arrays.stream(threads)
                .collect(Collectors.groupingBy(ThreadsByPool::key, TreeMap::new, Collectors.counting()));
    }

    private static String key(ThreadInfo thread) {
        return pool(thread.getThreadName()) + " · " + thread.getThreadState() + " · " + firstOwnFrame(thread);
    }

    private static String pool(String threadName) {
        return threadName.replaceFirst("-\\d+$", "");
    }

    private static String firstOwnFrame(ThreadInfo thread) {
        return Arrays.stream(thread.getStackTrace())
                .filter(frame -> !isParking(frame.getClassName()))
                .findFirst()
                .map(frame -> frame.getClassName() + "." + frame.getMethodName())
                .orElse("(no frames)");
    }

    private static boolean isParking(String className) {
        return Arrays.stream(PARKING_PACKAGES).anyMatch(className::startsWith);
    }
}
