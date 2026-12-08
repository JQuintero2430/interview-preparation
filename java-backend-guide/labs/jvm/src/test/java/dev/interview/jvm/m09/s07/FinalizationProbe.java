package dev.interview.jvm.m09.s07;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

// Child JVM main: drops one object with a finalizer, requests collections, and reports whether finalize ran and
// whether the JVM started its "Finalizer" thread.
public final class FinalizationProbe {

    private FinalizationProbe() {}

    public static void main(String[] args) throws InterruptedException {
        CountDownLatch finalized = new CountDownLatch(1);
        new CountingFinalizer(finalized);
        boolean ran = false;
        for (int i = 0; i < 20 && !ran; i++) {
            System.gc();
            ran = finalized.await(100, TimeUnit.MILLISECONDS);
        }
        boolean finalizerThread = Thread.getAllStackTraces().keySet().stream()
                .anyMatch(t -> t.getName().equals("Finalizer"));
        System.out.println("finalized=" + ran);
        System.out.println("finalizer thread=" + finalizerThread);
    }
}
