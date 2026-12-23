package dev.interview.concurrency.m12.s03;

import java.util.Map;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

// M12 §3: a read-mostly routing table. Thousands of route() calls per second share the read lock; a reload, rare,
// takes the write lock. A reader that finds the table stale cannot upgrade its read lock, so it releases it, takes
// the write lock, checks again, reloads, and downgrades (read lock taken before the write lock is released), so
// the routes it then reads are the ones it loaded.
public final class RoutingTable {

    private final ReentrantReadWriteLock rwl = new ReentrantReadWriteLock();
    private final Lock read = rwl.readLock();
    private final Lock write = rwl.writeLock();
    private final RouteSource source;
    private Map<String, String> routes = Map.of(); // guarded by rwl
    private boolean stale = true; // guarded by rwl

    public RoutingTable(RouteSource source) {
        this.source = source;
    }

    // Returns the backend for a tenant, or null if it has no route. Loads the table first if it is stale.
    public String route(String tenant) {
        read.lock();
        if (stale) {
            read.unlock(); // a reader cannot upgrade: asking for the write lock now would wait forever
            reloadAndDowngrade(); // returns holding the read lock, or throws holding nothing
        }
        try {
            return routes.get(tenant);
        } finally {
            read.unlock();
        }
    }

    // The next route() call reloads the table.
    public void invalidate() {
        write.lock();
        try {
            stale = true;
        } finally {
            write.unlock();
        }
    }

    // For tests and metrics: how many read holds exist right now, and whether a writer holds the lock.
    int readLockCount() {
        return rwl.getReadLockCount();
    }

    boolean isWriteLocked() {
        return rwl.isWriteLocked();
    }

    private void reloadAndDowngrade() {
        write.lock();
        try {
            if (stale) { // check again: another reader may have reloaded between our unlock and our lock
                routes = Map.copyOf(source.load());
                stale = false;
            }
            read.lock(); // downgrade: a writer may take the read lock
        } finally {
            write.unlock(); // still holding the read lock, so no writer can change routes before we read them
        }
    }
}
