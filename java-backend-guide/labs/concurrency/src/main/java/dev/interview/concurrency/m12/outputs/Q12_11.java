package dev.interview.concurrency.m12.outputs;

import java.util.concurrent.locks.ReentrantLock;

// Q12.11: the payment service after the release. Payments move money from a customer to a merchant and refunds,
// new in the release, move it back through the same transfer method, which locks the source account first. A payment
// and a refund between the same two accounts at the same moment take the two locks in opposite order and deadlock.
// The fix orders the locks by account id, whatever the direction of the transfer.
public final class Q12_11 {

    private Q12_11() {}

    public static final class Account {
        private final long id;
        private final ReentrantLock lock = new ReentrantLock();
        private long balanceCents; // guarded by lock

        public Account(long id, long balanceCents) {
            this.id = id;
            this.balanceCents = balanceCents;
        }

        public long id() {
            return id;
        }

        public ReentrantLock lock() {
            return lock;
        }

        public long balanceCents() {
            lock.lock();
            try {
                return balanceCents;
            } finally {
                lock.unlock();
            }
        }

        void add(long cents) { // the caller holds lock
            balanceCents += cents;
        }
    }

    // Runs after a transfer holds its first lock and before it asks for the second. Production passes NONE; a test
    // passes a barrier, so that two transfers each hold one lock before either asks for the other.
    @FunctionalInterface
    public interface BetweenLocks {
        BetweenLocks NONE = () -> {};

        void pause() throws InterruptedException;
    }

    public interface Payments {
        void pay(Account customer, Account merchant, long cents) throws InterruptedException;

        void refund(Account merchant, Account customer, long cents) throws InterruptedException;
    }

    // The release: both paths lock the account the money leaves first, so a refund locks in the opposite order of
    // the payment it reverses.
    public static final class ReleasedPayments implements Payments {
        private final BetweenLocks betweenLocks;

        public ReleasedPayments(BetweenLocks betweenLocks) {
            this.betweenLocks = betweenLocks;
        }

        @Override
        public void pay(Account customer, Account merchant, long cents) throws InterruptedException {
            transfer(customer, merchant, cents);
        }

        @Override
        public void refund(Account merchant, Account customer, long cents) throws InterruptedException {
            transfer(merchant, customer, cents);
        }

        private void transfer(Account from, Account to, long cents) throws InterruptedException {
            from.lock().lockInterruptibly();
            try {
                betweenLocks.pause();
                to.lock().lockInterruptibly();
                try {
                    from.add(-cents);
                    to.add(cents);
                } finally {
                    to.lock().unlock();
                }
            } finally {
                from.lock().unlock();
            }
        }
    }

    // The fix: every transfer locks the account with the lower id first, so no cycle of waiting threads can form.
    public static final class OrderedPayments implements Payments {

        @Override
        public void pay(Account customer, Account merchant, long cents) throws InterruptedException {
            transfer(customer, merchant, cents);
        }

        @Override
        public void refund(Account merchant, Account customer, long cents) throws InterruptedException {
            transfer(merchant, customer, cents);
        }

        private static void transfer(Account from, Account to, long cents) throws InterruptedException {
            if (from.id() == to.id()) {
                throw new IllegalArgumentException("a transfer needs two accounts: " + from.id());
            }
            Account first = from.id() < to.id() ? from : to;
            Account second = first == from ? to : from;
            first.lock().lockInterruptibly();
            try {
                second.lock().lockInterruptibly();
                try {
                    from.add(-cents);
                    to.add(cents);
                } finally {
                    second.lock().unlock();
                }
            } finally {
                first.lock().unlock();
            }
        }
    }
}
