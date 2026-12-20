package dev.interview.concurrency.m11.outputs;

// Q11.16: two classes from a code review, each locking the wrong object, and their fixes.
public final class Q11_16 {

    private Q11_16() {}

    // Bug 1: issues ticket numbers from one sequence shared by every instance (the field is static), but issue()
    // locks the instance, so two instances never exclude each other.
    public static final class TicketCounter {
        private static int issued;

        public synchronized int issue() {
            return ++issued;
        }

        public static synchronized int issuedSoFar() {
            return issued;
        }

        static synchronized void reset() {
            issued = 0;
        }
    }

    // Bug 2: a string literal as the lock. Every "LOCK" literal in the JVM is the same interned String object.
    public static final class InvoiceNumbers {
        private int next = 1;

        public int take() {
            synchronized ("LOCK") {
                return next++;
            }
        }
    }

    // Fix 1: static state under one static lock, shared by every instance.
    public static final class FixedTicketCounter {
        private static final Object LOCK = new Object();
        private static int issued;

        public int issue() {
            synchronized (LOCK) {
                return ++issued;
            }
        }

        public static int issuedSoFar() {
            synchronized (LOCK) {
                return issued;
            }
        }

        static void reset() {
            synchronized (LOCK) {
                issued = 0;
            }
        }
    }

    // Fix 2: a private final lock object that no other code can reach.
    public static final class FixedInvoiceNumbers {
        private final Object lock = new Object();
        private int next = 1;

        public int take() {
            synchronized (lock) {
                return next++;
            }
        }
    }
}
