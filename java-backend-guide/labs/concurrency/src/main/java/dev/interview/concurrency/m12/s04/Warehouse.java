package dev.interview.concurrency.m12.s04;

import java.util.concurrent.locks.ReentrantLock;

// M12 §4: one warehouse's stock, guarded by the warehouse's own lock. The id is unique and never changes, which is
// what lets StockTransfers use it as the global lock order.
public final class Warehouse {

    private final long id;
    private final ReentrantLock lock = new ReentrantLock();
    private int stock; // guarded by lock

    public Warehouse(long id, int stock) {
        if (stock < 0) {
            throw new IllegalArgumentException("stock must not be negative: " + stock);
        }
        this.id = id;
        this.stock = stock;
    }

    public long id() {
        return id;
    }

    public int stock() {
        lock.lock();
        try {
            return stock;
        } finally {
            lock.unlock();
        }
    }

    ReentrantLock lock() {
        return lock;
    }

    // The caller holds this warehouse's lock.
    void take(int units) {
        if (units > stock) {
            throw new IllegalStateException("warehouse " + id + " has " + stock + " units, " + units + " requested");
        }
        stock -= units;
    }

    // The caller holds this warehouse's lock.
    void put(int units) {
        stock += units;
    }
}
