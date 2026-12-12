package dev.interview.jvm.m10.s06;

// Two workloads with a known profile, so a test can check that JFR names the right method:
// quote() only computes (CPU, no allocation in its loop), labels() only allocates.
public final class PricingWork {

    // Each label escapes through this field, so escape analysis cannot remove the allocation (08 §3).
    private static volatile byte[] lastLabel;

    private PricingWork() {}

    public static long quote(long rounds) {
        long hash = 1;
        for (long i = 0; i < rounds; i++) {
            hash = hash * 31 + (i ^ (hash >>> 7));
        }
        return hash;
    }

    public static int labels(int count) {
        int bytes = 0;
        for (int i = 0; i < count; i++) {
            byte[] label = new byte[1024];
            label[0] = (byte) i;
            lastLabel = label;
            bytes += label.length;
        }
        return bytes;
    }
}
