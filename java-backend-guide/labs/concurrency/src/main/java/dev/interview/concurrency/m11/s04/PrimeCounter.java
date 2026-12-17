package dev.interview.concurrency.m11.s04;

// A CPU-bound task that can be cancelled (M11 §4). Nothing interrupts a thread that is computing: the loop must ask.
// It polls every 1,024 candidates and, when asked to stop, throws InterruptedException after Thread.interrupted()
// has cleared the status, the same convention as the JDK's own blocking methods.
public final class PrimeCounter {

    private static final int POLL_MASK = 1023;

    private PrimeCounter() {}

    public static long countPrimesBelow(long limit) throws InterruptedException {
        long count = 0;
        for (long candidate = 2; candidate < limit; candidate++) {
            if ((candidate & POLL_MASK) == 0 && Thread.interrupted()) {
                throw new InterruptedException("prime count cancelled at " + candidate);
            }
            if (isPrime(candidate)) {
                count++;
            }
        }
        return count;
    }

    static boolean isPrime(long n) {
        for (long divisor = 2; divisor * divisor <= n; divisor++) {
            if (n % divisor == 0) {
                return false;
            }
        }
        return n >= 2;
    }
}
